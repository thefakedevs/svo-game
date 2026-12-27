package ru.lavafrai.svogame.velocity

import com.google.inject.Inject
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent
import com.velocitypowered.api.plugin.Plugin
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import com.velocitypowered.api.proxy.server.RegisteredServer
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.consumeEach
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.title.Title
import net.kyori.adventure.translation.GlobalTranslator
import net.kyori.adventure.translation.TranslationStore
import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.game.status.SvoGameStatus
import ru.lavafrai.svogame.shared.models.match.EventServerPurpose
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import ru.lavafrai.svogame.shared.models.match.MatchRoster
import ru.lavafrai.svogame.shared.models.match.MatchSide
import ru.lavafrai.svogame.shared.models.match.MatchResult
import ru.lavafrai.svogame.shared.models.match.TriggerSides
import com.velocitypowered.api.command.CommandSource
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.velocity.command.SvoVelocityCommands
import ru.lavafrai.svogame.velocity.connector.GameServerConnector
import ru.lavafrai.svogame.velocity.connector.GameServerEvent
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.velocity.returning.ReturnToLobbyService
import ru.lavafrai.svogame.velocity.di.velocityModule
import ru.lavafrai.svogame.velocity.util.JedisConnectionHolder
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import ru.lavafrai.svogame.velocity.util.tryToLoadConfig
import ru.lavafrai.svogame.velocity.backend.SquadBackendClient
import ru.lavafrai.svogame.velocity.backend.SquadBackendException
import ru.lavafrai.svogame.velocity.backend.SquadMembershipCache
import ru.lavafrai.svogame.velocity.catalog.EventServerCatalog
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.shared.models.toPlayerId
import java.util.*
import kotlin.jvm.optionals.getOrNull
import kotlin.time.Duration.Companion.seconds

private const val EXTRACTION_SQUAD_SIZE = 4

@Plugin(
    id = "svo-velocity-plugin",
    name = "svo-velocity-plugin",
    version = "1.2.0-test.5"
)
class SvoVelocityPlugin @Inject constructor(
    val server: ProxyServer,
    val logger: Logger,
): KoinComponent {
    private val jedisHolder: JedisConnectionHolder by inject()
    private val returnToLobbyService: ReturnToLobbyService by inject()
    private val squadBackendClient: SquadBackendClient by inject()
    val eventServerCatalog: EventServerCatalog by inject()

    val pluginScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var currentMatchId: UUID? = null

    // Job текущего запуска/подготовки игры, чтобы можно было отменить
    private var startGameJob: Job? = null

    init {
        val initialConfig = tryToLoadConfig()
        val module = module {
            single<SvoVelocityPlugin> { this@SvoVelocityPlugin }
            single<Logger> { this@SvoVelocityPlugin.logger }
            single<ProxyServer> { this@SvoVelocityPlugin.server }
            single { VelocityConfigHolder(initialConfig) }
            single { JedisConnectionHolder(get()) }
            single<CoroutineScope> { pluginScope }
        }

        startKoin {
            modules(module, velocityModule)
        }

    }

    @Volatile private var gameStatus: SvoGameStatus = SvoGameStatus.Idle()
    val teamManager = TeamManager(server)
    val triggerLobby = TriggerLobby(this)
    private var preparingOnServer = false
    val commands = SvoVelocityCommands(this)

    lateinit var lobbyServer: RegisteredServer
    lateinit var gameServer: RegisteredServer


    @Subscribe
    fun onProxyInitialization(event: ProxyInitializeEvent) {
        val configHolder: VelocityConfigHolder by inject()
        val config = configHolder.config
        logger.info("Initializing SvoVelocityPlugin version 1.2.0-test.5")
        lobbyServer = findServerByName(config.lobbyServerName)
        gameServer = findServerByName(config.gameServerName)

        val squadMembershipCache: SquadMembershipCache by inject()
        squadMembershipCache.start()

        initTranslations()

        server.eventManager.register(this, SvoVelocityPluginListener(this))

        try {
            SvoPlaceholderExpansion(teamManager, squadMembershipCache, triggerLobby).register()
            logger.info("MiniPlaceholders expansion registered")
        } catch (e: NoClassDefFoundError) {
            logger.warn("MiniPlaceholders not found, skipping placeholder expansion registration")
        }

        commands.register()
        listenForMatches()
        startTriggerRecovery()
    }

    fun listenForMatches() = pluginScope.launch {
        val connector: GameServerConnector by inject()
        connector.eventChannel.consumeEach { event ->
            when (event) {
                is GameServerEvent.GameFinished -> finishGame(event.event)
                is GameServerEvent.RosterChanged -> {
                    val active = (getStatus() as? SvoGameStatus.InGame)?.ongoingGame
                    if (active?.modeId == GameModeIds.TRIGGER && active.gameId.toString() == event.matchId) {
                        try {
                            TriggerRecovery(this@SvoVelocityPlugin, jedisHolder).reconcile()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            logger.warn("Trigger roster refresh deferred ({})", e.javaClass.simpleName)
                        }
                    }
                }
            }
        }
    }

    fun startTriggerRecovery() = TriggerRecovery(this, jedisHolder).start()

    @Synchronized
    internal fun restoreTrigger(before: SvoGameStatus, game: OngoingGame) {
        if (gameStatus !== before || triggerLobby.pending) return
        val current = (before as? SvoGameStatus.InGame)?.ongoingGame
        if (current != null && current.gameId != game.gameId) return
        currentMatchId = game.gameId
        returnToLobbyService.registerMatch(game.gameId, game.players.map { it.uuid }, timeoutMs = null)
        gameStatus = SvoGameStatus.InGame(game)
        triggerLobby.started()
        logger.info("Restored trigger {} with {} participants", game.gameId, game.players.size)
        val missing = game.players.toSet() - current?.players.orEmpty().toSet()
        lobbyServer.playersConnected.filter { it.uniqueId.toPlayerId() in missing }
            .forEach { it.createConnectionRequest(gameServer).fireAndForget() }
    }

    @Subscribe
    fun onProxyShutdown(event: ProxyShutdownEvent) {
        pluginScope.cancel()
        jedisHolder.pooled().close()
    }

    private fun initTranslations() {
        val store = TranslationStore.messageFormat(Key.key("svogame:messages"))
        val baseName = "messages"
        val locales = listOf(Locale.forLanguageTag("en-US"), Locale.forLanguageTag("ru-RU"))
        for (locale in locales) {
            try {
                // Java 21+ reads UTF-8 bundles natively. Velocity 4 no longer ships Adventure's control.
                val bundle = ResourceBundle.getBundle(baseName, locale, javaClass.classLoader)
                store.registerAll(locale, bundle, true)
                logger.info("Registered translations for locale ${locale.toLanguageTag()}")
            } catch (_: MissingResourceException) {
                logger.warn("No resource bundle found for locale ${locale.toLanguageTag()}")
            }
        }
        GlobalTranslator.translator().addSource(store)
        logger.info("GlobalTranslator messageFormat source registered")
    }

    private fun findServerByName(name: String): RegisteredServer {
        val server = server.allServers.firstOrNull { it.serverInfo.name == name } ?: run {
            logger.error("Failed to initialize SvoVelocityPlugin: server \"$name\" not found")
            error("Не найден сервер $name")
        }
        return server
    }

    fun selectPlayerInitialServer(player: Player): RegisteredServer {
        if (returnToLobbyService.hasPendingLobbyReturn(player.uniqueId)) return lobbyServer
        val match = (gameStatus as? SvoGameStatus.InGame)?.ongoingGame
        return if (match?.players?.any { it.uuid == player.uniqueId } == true) gameServer else lobbyServer
    }

    @Synchronized
    fun startGame(modeId: GameModeId, map: MapId, source: CommandSource): Boolean {
        if (!isIdle() || triggerLobby.pending) {
            source.sendMessage(Component.text("Дождитесь окончания текущей операции", NamedTextColor.RED))
            return false
        }
        val spec = try {
            if (modeId == GameModeIds.TRIGGER) triggerLobby.boot(map) else null
        } catch (e: Exception) {
            source.sendMessage(Component.text(e.message ?: "Проверьте состав trigger", NamedTextColor.RED))
            return false
        }
        val pending = SvoGameStatus.PreparingGame()
        gameStatus = pending
        val job = pluginScope.launch(start = CoroutineStart.LAZY) {
            try {
                gameInitializationSequence(modeId, map, spec, pending)
            } catch (e: CancellationException) {
                logger.info("Game start cancelled by admin")
                throw e
            } catch (e: Exception) {
                logger.error("Failed to start game", e)
                val message = Component.translatable("messages.start-game.failed", Component.text(e.message ?: "SVO")).color(NamedTextColor.RED)
                source.sendMessage(message)
                lobbyServer.playersConnected.filterNot { it === source }.forEach { it.sendMessage(message) }
            } finally {
                synchronized(this@SvoVelocityPlugin) {
                    if (gameStatus === pending) gameStatus = SvoGameStatus.Idle()
                    if (startGameJob === coroutineContext.job) {
                        preparingOnServer = false
                        startGameJob = null
                    }
                }
            }
        }
        startGameJob = job
        job.start()
        return true
    }

    fun startEdit(modeId: GameModeId, map: MapId, source: net.kyori.adventure.audience.Audience? = null) {
        startGameJob = pluginScope.launch {
            try {
                gameStatus = SvoGameStatus.PreparingGame()
                logger.info("[SVO][extraction] Sending wipe request purpose=MAP_EDIT")
                source?.sendMessage(
                    Component.text("Extraction edit: wipe/restart request sent for map ${map.id}.", NamedTextColor.YELLOW)
                )
                val connector: GameServerConnector by inject()
                connector.pregameWipe(
                    modeId = modeId,
                    map = map.id,
                    matchBootSpec = null,
                    purpose = EventServerPurpose.MAP_EDIT,
                ).getOrThrow()
                source?.sendMessage(
                    Component.text("Extraction edit: event server restarted and map is ready.", NamedTextColor.GREEN)
                )
                val editSessionId = UUID.randomUUID()
                gameStatus = SvoGameStatus.EditingMap(modeId, map, editSessionId)
                logger.info("[SVO][extraction] Edit mode ready modeId=${modeId.value} mapId=${map.id} editSessionId=$editSessionId")
            } catch (e: Throwable) {
                if (e is CancellationException) {
                    logger.info("Edit start cancelled by admin")
                    gameStatus = SvoGameStatus.Idle()
                    return@launch
                }
                logger.error("Failed to start edit mode", e)
                source?.sendMessage(
                    Component.text("Extraction edit failed: ${e.message ?: e}", NamedTextColor.RED)
                )
                lobbyServer.playersConnected.forEach { p ->
                    val message = Component.text("Failed to start edit mode: ${e.message ?: e}", NamedTextColor.RED)
                    p.sendMessage(message)
                }
                gameStatus = SvoGameStatus.Idle()
            } finally {
                startGameJob = null
            }
        }
    }

    fun stopEdit(): Boolean {
        val status = gameStatus
        if (status !is SvoGameStatus.EditingMap) return false
        pluginScope.launch {
            try {
                val connector: GameServerConnector by inject()
                connector.stopEdit("proxy_edit_stop").getOrThrow()
            } catch (e: Throwable) {
                logger.warn("Failed to stop edit mode on event server: ${e.message}", e)
            } finally {
                gameStatus = SvoGameStatus.Idle()
            }
        }
        return true
    }

    private suspend fun gameInitializationSequence(
        modeId: GameModeId, map: MapId, triggerSpec: MatchBootSpec?, pending: SvoGameStatus.PreparingGame,
    ): OngoingGame {
        val connector: GameServerConnector by inject()
        val matchBootSpec = when (modeId) {
            GameModeIds.TRIGGER -> requireNotNull(triggerSpec)
            GameModeIds.EXTRACTION -> buildExtractionBootSpec(map)
            GameModeIds.CTF -> null
            else -> error("Неизвестный режим $modeId")
        }
        if (triggerSpec != null) {
            val catalog = eventServerCatalog.capabilities()
            check(catalog.runtimeEnabled && catalog.installedModes.any { it.id == modeId }) {
                "Сервер игры не подтвердил поддержку trigger"
            }
            check(catalog.availableMaps.isEmpty() || map in catalog.availableMaps) { "Неизвестная карта ${map.id}" }
        }
        showPregameWipeMessage()
        val wipeResult = connector.pregameWipe(modeId, map.id, matchBootSpec)
        wipeResult.getOrThrow()
        synchronized(this) {
            check(gameStatus === pending) { "Запуск отменён" }
            preparingOnServer = true
        }
        showPrepareGameMessage()
        val ongoingGame = connector.prepareGame(
            modeId = modeId,
            attackPlayers = if (matchBootSpec == null) teamManager.attackTeam.toList() else emptyList(),
            defensePlayers = if (matchBootSpec == null) teamManager.defenseTeam.toList() else emptyList(),
            spectatorPlayers = matchBootSpec?.roster?.spectators ?: teamManager.spectatorsTeam,
            matchBootSpec = matchBootSpec,
        ).getOrThrow()
        val matchId = ongoingGame.gameId
        check(ongoingGame.modeId == modeId && (matchBootSpec == null || matchId == matchBootSpec.matchId)) {
            "Сервер подтвердил другой матч"
        }
        currentMatchId = matchId
        returnToLobbyService.registerMatch(
            matchId = matchId,
            players = ongoingGame.players.map { it.uuid },
            timeoutMs = null,
        )
        showGamePreparedMessage()
        if (modeId == GameModeIds.CTF) queueLobbySpawnTeleport(ongoingGame.players.map { it.uuid })
        synchronized(this) {
            gameStatus = SvoGameStatus.InGame(ongoingGame)
            triggerLobby.started()
        }
        delay(800)
        if ((gameStatus as? SvoGameStatus.InGame)?.ongoingGame?.gameId != matchId) return ongoingGame
        ongoingGame.players.forEach {
            val player = lobbyServer.playersConnected.firstOrNull { p -> p.uniqueId == it.uuid } ?: return@forEach
            player.createConnectionRequest(gameServer).fireAndForget()
        }
        return ongoingGame
    }

    private fun buildExtractionBootSpec(map: MapId): MatchBootSpec {
        val onlinePlayers = server.allPlayers.sortedBy { it.username.lowercase() }
        val onlineByUuid = onlinePlayers.associateBy { it.uniqueId }
        val spectators = teamManager.spectatorsTeam
            .mapNotNull { playerId -> onlineByUuid[playerId.uuid]?.uniqueId?.toPlayerId() }
            .distinctBy { it.uuid }
        val spectatorUuids = spectators.map { it.uuid }.toSet()
        val squadPlayers = onlinePlayers
            .filter { it.uniqueId !in spectatorUuids }
            .map { it.uniqueId.toPlayerId() }
            .distinctBy { it.uuid }

        val sides = buildExtractionSidesFromBackend(squadPlayers)

        logger.info("[SVOEX] Squad roster built squadCount=${sides.size} players=${squadPlayers.size}")
        return MatchBootSpec(
            matchId = UUID.randomUUID(),
            modeId = GameModeIds.EXTRACTION,
            mapId = map,
            roster = MatchRoster(
                sides = sides,
                spectators = spectators,
            ),
        )
    }

    private fun buildExtractionSidesFromBackend(players: List<PlayerId>): List<MatchSide> {
        if (players.isEmpty()) return emptyList()
        val playerUuidSet = players.map { it.uuid }.toSet()
        val playerByUuid = players.associateBy { it.uuid }
        val sides = mutableListOf<MatchSide>()
        val assigned = mutableSetOf<UUID>()

        try {
            val responses = squadBackendClient.getSquadsByUsers(players.map { it.uuid })
            responses
                .sortedWith(compareBy({ it.squad.name.lowercase() }, { it.squad.id }))
                .forEach { response ->
                    val members = response.matchedUsers
                        .mapNotNull { user -> runCatching { UUID.fromString(user.id) }.getOrNull() }
                        .filter { it in playerUuidSet }
                        .distinct()
                        .mapNotNull { uuid -> playerByUuid[uuid] }
                    if (members.isEmpty()) return@forEach

                    members.chunked(EXTRACTION_SQUAD_SIZE).forEachIndexed { chunkIndex, chunk ->
                        val suffix = if (chunkIndex == 0) "" else "_${chunkIndex + 1}"
                        val squadId = uniqueExtractionSquadId(
                            sanitizeExtractionSquadId(response.squad.id, fallback = "squad_${sides.size + 1}") + suffix,
                            sides,
                        )
                        sides += MatchSide(
                            id = squadId,
                            displayName = if (chunkIndex == 0) response.squad.name else "${response.squad.name} ${chunkIndex + 1}",
                            players = chunk,
                        )
                        assigned += chunk.map { it.uuid }
                    }
                }
        } catch (e: SquadBackendException) {
            logger.warn("[SVOEX] Failed to load backend squads for extraction: {}", e.message)
        } catch (e: Exception) {
            logger.warn("[SVOEX] Unexpected error while loading backend squads for extraction", e)
        }

        players
            .filter { it.uuid !in assigned }
            .sortedBy { it.uuid.toString() }
            .forEach { player ->
                val squadId = uniqueExtractionSquadId("solo_${player.uuid.toString().take(8)}", sides)
                sides += MatchSide(
                    id = squadId,
                    displayName = "Solo ${player.uuid.toString().take(8)}",
                    players = listOf(player),
                )
            }

        return sides
    }

    private fun sanitizeExtractionSquadId(raw: String, fallback: String): String {
        val sanitized = raw.lowercase()
            .map { char -> if (char.isLetterOrDigit() || char == '_' || char == '-') char else '_' }
            .joinToString("")
            .trim('_', '-')
        return sanitized.ifBlank { fallback }
    }

    private fun uniqueExtractionSquadId(base: String, existing: List<MatchSide>): String {
        val used = existing.map { it.id }.toSet()
        if (base !in used) return base
        var index = 2
        while ("${base}_$index" in used) {
            index++
        }
        return "${base}_$index"
    }

    /**
     * Тот же механизм, что возврат с дуэли: лобби-мод по ключу [RedisPaths.DUEL_LOBBY_SPAWN_TELEPORT_PREFIX]
     * телепортирует на спавн overworld — выводит из ямы, чтобы не ломать отсчёт/КД дуэлей перед CTF.
     */
    private fun queueLobbySpawnTeleport(uuids: Collection<UUID>) {
        val prefix = RedisPaths.DUEL_LOBBY_SPAWN_TELEPORT_PREFIX
        uuids.distinct().forEach { uuid ->
            try {
                jedisHolder.pooled().setex("$prefix$uuid", 120, "1")
            } catch (e: Exception) {
                logger.warn("CTF pre-start lobby spawn teleport flag: {}", e.message)
            }
        }
    }

    @Synchronized
    fun finishGame(response: GameFinishedResponse) {
        val current = (gameStatus as? SvoGameStatus.InGame)?.ongoingGame ?: return
        val game = response.game
        if (game.gameId != current.gameId || current.modeId != game.modeId) {
            logger.warn("Ignoring finish for stale match {}", game.gameId)
            return
        }
        returnToLobbyService.completeMatch(
            game.gameId, (current.players + game.players).map { it.uuid }, "${game.modeId} finished",
        )
        currentMatchId = null
        triggerLobby.reset()
        gameStatus = SvoGameStatus.Idle()
        if (game.result?.reason == "cancelled") {
            showGameCancelledMessage()
        } else pluginScope.launch {
            delay(7.seconds)
            if (isIdle()) showGameFinishedMessage(response.winner, game.result)
        }
    }

    fun getStatus(): SvoGameStatus {
        return gameStatus
    }

    fun updateGameStatus(newStatus: SvoGameStatus) {
        gameStatus = newStatus
    }

    fun showGameFinishedMessage(wonTeam: SvoTeam?, result: MatchResult?) {
        lobbyServer.playersConnected.forEach { p ->
            val titleText = Component.translatable("messages.game-finished.title").color(NamedTextColor.GOLD)
            val subtitleText = if (result != null) {
                val winner = result.winnerId?.let { TriggerSides.names[it] }
                val status = if (winner == null) "Ничья" else "Победили $winner"
                val scores = result.scores.entries.joinToString("   ") { (id, points) -> "${TriggerSides.names[id]} $points" }
                Component.text("$status   ·   $scores", NamedTextColor.YELLOW)
            } else if (wonTeam != null) {
                when (wonTeam) {
                    SvoTeam.Attack -> Component.translatable("messages.game-finished.subtitle.attack-won").color(NamedTextColor.YELLOW)
                    SvoTeam.Defense -> Component.translatable("messages.game-finished.subtitle.defense-won").color(NamedTextColor.YELLOW)
                    else -> Component.translatable("messages.game-finished.subtitle.draw").color(NamedTextColor.YELLOW)
                }
            } else {
                Component.translatable("messages.game-finished.subtitle.draw").color(NamedTextColor.YELLOW)
            }
            val title = Title.title(titleText, subtitleText)
            p.showTitle(title)
        }
    }

    fun showPregameWipeMessage() {
        lobbyServer.playersConnected.forEach { p ->
            val titleText = Component.translatable("messages.pregame-wipe.title").color(NamedTextColor.GOLD)
            val subtitleText = Component.translatable("messages.pregame-wipe.subtitle").color(NamedTextColor.YELLOW)
            val title = Title.title(titleText, subtitleText)
            p.showTitle(title)
        }
    }

    fun showPrepareGameMessage() {
        lobbyServer.playersConnected.forEach { p ->
            val titleText = Component.translatable("messages.prepare-game.title").color(NamedTextColor.GOLD)
            val subtitleText = Component.translatable("messages.prepare-game.subtitle").color(NamedTextColor.YELLOW)
            val title = Title.title(titleText, subtitleText)
            p.showTitle(title)
        }
    }

    fun showGamePreparedMessage() {
        lobbyServer.playersConnected.forEach { p ->
            val message = Component.translatable("messages.game-prepared").color(NamedTextColor.GREEN)
            p.sendMessage(message)
        }
    }

    // Новое: сообщение об отмене игры
    fun showGameCancelledMessage() {
        lobbyServer.playersConnected.forEach { p ->
            val titleText = Component.translatable("messages.cancel-game.title").color(NamedTextColor.GOLD)
            val subtitleText = Component.translatable("messages.cancel-game.subtitle").color(NamedTextColor.YELLOW)
            val title = Title.title(titleText, subtitleText)
            p.showTitle(title)
        }
    }

    fun isIdle() = gameStatus is SvoGameStatus.Idle
    fun isInGame() = gameStatus is SvoGameStatus.InGame

    // Новое: отмена текущей подготовки/игры
    @Synchronized
    fun cancelGame(source: CommandSource): Boolean {
        return when (val status = gameStatus) {
            is SvoGameStatus.PreparingGame -> {
                if (preparingOnServer) {
                    source.sendMessage(Component.text("Дождитесь подтверждения запуска и повторите /svo cancel", NamedTextColor.YELLOW))
                    return false
                }
                startGameJob?.cancel()
                startGameJob = null
                gameStatus = SvoGameStatus.Idle()
                showGameCancelledMessage()
                true
            }
            is SvoGameStatus.InGame -> {
                val ongoing = status.ongoingGame
                if (ongoing.modeId == GameModeIds.TRIGGER) {
                    pluginScope.launch {
                        val connector: GameServerConnector by inject()
                        connector.cancelTrigger(ongoing.gameId).fold(
                            { source.sendMessage(Component.text("Сервер остановил матч. Возвращаем игроков.", NamedTextColor.GREEN)) },
                            { source.sendMessage(Component.text("Остановка не подтверждена. ${it.message}", NamedTextColor.RED)) },
                        )
                    }
                    return true
                }
                currentMatchId?.let { matchId ->
                    returnToLobbyService.completeMatch(
                        matchId = matchId,
                        fallbackPlayers = ongoing.players.map { it.uuid },
                        reason = "ctf cancelled",
                    )
                    currentMatchId = null
                } ?: sendParticipantsToLobby(ongoing.players)
                gameStatus = SvoGameStatus.Idle()
                showGameCancelledMessage()
                true
            }
            is SvoGameStatus.EditingMap -> stopEdit()
            else -> false
        }
    }

    /**
     * Sends everyone listed in the match to the lobby. Uses proxy-wide lookup so players are moved
     * even if they are not currently on [gameServer] (e.g. another backend or routing edge case).
     */
    private fun sendParticipantsToLobby(participants: Collection<PlayerId>) {
        sendPlayerUuidsToLobby(participants.map { it.uuid })
    }

    /**
     * Перенос на сервер лобби (имя лобби из конфига).
     * Перед переключением ставит ключ в Redis — лобби-мод телепортирует на спавн overworld после входа.
     */
    fun sendPlayerUuidsToLobby(uuids: Collection<UUID>) {
        val lobbyName = lobbyServer.serverInfo.name
        val prefix = RedisPaths.DUEL_LOBBY_SPAWN_TELEPORT_PREFIX
        uuids.distinct().forEach { uuid ->
            try {
                jedisHolder.pooled().setex("$prefix$uuid", 120, "1")
            } catch (e: Exception) {
                logger.warn("Redis lobby spawn flag: {}", e.message)
            }
        }
        returnToLobbyService.requestLobbyReturn(uuids, "direct lobby return request")
    }

    fun reloadVelocityConfig(): ConfigReloadResult {
        val holder: VelocityConfigHolder by inject()
        return try {
            holder.reload()
            val jh: JedisConnectionHolder by inject()
            jh.reloadAfterConfigChange()
            val cfg = holder.config
            val warnings = mutableListOf<String>()
            val lobby = server.allServers.firstOrNull { it.serverInfo.name == cfg.lobbyServerName }
            if (lobby != null) {
                lobbyServer = lobby
            } else {
                warnings.add("Lobby server \"${cfg.lobbyServerName}\" not found")
            }
            val game = server.allServers.firstOrNull { it.serverInfo.name == cfg.gameServerName }
            if (game != null) {
                gameServer = game
            } else {
                warnings.add("Game server \"${cfg.gameServerName}\" not found")
            }
            logger.info("Reloaded svo-velocity-config.json (warnings: {})", warnings.size)
            ConfigReloadResult.Success(warnings)
        } catch (e: Throwable) {
            logger.error("Config reload failed", e)
            ConfigReloadResult.Failure(e.message ?: e.toString())
        }
    }

    sealed class ConfigReloadResult {
        data class Success(val warnings: List<String>) : ConfigReloadResult()
        data class Failure(val message: String) : ConfigReloadResult()
    }
}
