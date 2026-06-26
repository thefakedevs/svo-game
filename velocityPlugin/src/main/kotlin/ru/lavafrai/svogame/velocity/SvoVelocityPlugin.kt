package ru.lavafrai.svogame.velocity

import com.google.inject.Inject
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent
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
import net.kyori.adventure.util.UTF8ResourceBundleControl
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
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.velocity.command.DuelCommand
import ru.lavafrai.svogame.velocity.command.SvoVelocityCommands
import ru.lavafrai.svogame.velocity.connector.GameServerConnector
import ru.lavafrai.svogame.velocity.connector.GameServerEvent
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.velocity.duel.DuelLeaderboardPublisher
import ru.lavafrai.svogame.velocity.duel.DuelStatsStore
import ru.lavafrai.svogame.velocity.duel.DuelPitRegionPublisher
import ru.lavafrai.svogame.velocity.duel.DuelManager
import ru.lavafrai.svogame.velocity.duel.DuelRedisSubscriber
import ru.lavafrai.svogame.velocity.duel.PlayerRoutingService
import ru.lavafrai.svogame.velocity.returning.ReturnToLobbyService
import ru.lavafrai.svogame.velocity.spatia.SpatiaEventPoller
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
    version = BuildConstants.VERSION
)
class SvoVelocityPlugin @Inject constructor(
    val server: ProxyServer,
    val logger: Logger,
): KoinComponent {
    private val jedisHolder: JedisConnectionHolder by inject()
    private val returnToLobbyService: ReturnToLobbyService by inject()
    private val squadBackendClient: SquadBackendClient by inject()
    val eventServerCatalog: EventServerCatalog by inject()

    val pluginScope = CoroutineScope(Dispatchers.Default)
    private var currentCtfMatchId: UUID? = null

    // Job текущего запуска/подготовки игры, чтобы можно было отменить
    private var startGameJob: Job? = null

    init {
        val initialConfig = try { tryToLoadConfig() } catch (e: Throwable) { server.shutdown(); throw e }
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

        pluginScope.launch {
            val connector: GameServerConnector by inject()
            connector.eventChannel.consumeEach { event ->
                when (event) {
                    is GameServerEvent.GameFinished -> {
                        finishGame(event.event)
                    }
                }
            }
        }
    }

    private var gameStatus: SvoGameStatus = SvoGameStatus.Idle()
    val teamManager = TeamManager(server)
    val commands = SvoVelocityCommands(this)

    lateinit var lobbyServer: RegisteredServer
    lateinit var gameServer: RegisteredServer

    private val playerRoutingService: PlayerRoutingService by inject()

    @Subscribe
    fun onProxyInitialization(event: ProxyInitializeEvent) {
        val configHolder: VelocityConfigHolder by inject()
        val config = configHolder.config
        logger.info("Initializing SvoVelocityPlugin version ${BuildConstants.VERSION}")
        lobbyServer = findServerByName(config.lobbyServerName)
        gameServer = findServerByName(config.gameServerName)

        val duelStats: DuelStatsStore by inject()
        duelStats.load()
        val pitPublisher: DuelPitRegionPublisher by inject()
        pitPublisher.publishPitRegionIfEnabled()
        val duelLeaderboardPublisher: DuelLeaderboardPublisher by inject()
        duelLeaderboardPublisher.start()
        val duelRedis: DuelRedisSubscriber by inject()
        duelRedis.start()
        val spatiaPoller: SpatiaEventPoller by inject()
        spatiaPoller.start()
        val squadMembershipCache: SquadMembershipCache by inject()
        squadMembershipCache.start()

        initTranslations()

        server.eventManager.register(this, SvoVelocityPluginListener(this))

        try {
            SvoPlaceholderExpansion(teamManager, squadMembershipCache).register()
            logger.info("MiniPlaceholders expansion registered")
        } catch (e: NoClassDefFoundError) {
            logger.warn("MiniPlaceholders not found, skipping placeholder expansion registration")
        }

        commands.register()
        val duelManager: DuelManager by inject()
        DuelCommand.register(this, duelManager)
    }

    private fun initTranslations() {
        val store = TranslationStore.messageFormat(Key.key("svogame:messages"))
        val baseName = "messages"
        val locales = listOf(Locale.forLanguageTag("en-US"), Locale.forLanguageTag("ru-RU"))
        for (locale in locales) {
            try {
                val bundle = ResourceBundle.getBundle(baseName, locale, UTF8ResourceBundleControl.get())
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
            server.shutdown()
            error("")
        }
        return server
    }

    fun selectPlayerInitialServer(player: Player): RegisteredServer {
        return playerRoutingService.resolveInitialServer(player)
    }

    fun startGame(map: MapId) {
        startGame(GameModeIds.CTF, map)
    }

    fun startGame(modeId: GameModeId, map: MapId) {
        startGameJob = pluginScope.launch {
            try {
                gameStatus = SvoGameStatus.PreparingGame()
                gameInitializationSequence(modeId, map)
            } catch (e: Throwable) {
                if (e is CancellationException) {
                    logger.info("Game start cancelled by admin")
                    gameStatus = SvoGameStatus.Idle()
                    return@launch
                }
                logger.error("Failed to start game", e)
                lobbyServer.playersConnected.forEach { p ->
                    val message = Component.translatable("messages.start-game.failed", Component.text(e.message ?: e.toString())).color(NamedTextColor.RED)
                    p.sendMessage(message)
                }
                gameStatus = SvoGameStatus.Idle()
            } finally {
                // Очистим job после завершения/отмены
                startGameJob = null
            }
        }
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

    suspend fun gameInitializationSequence(modeId: GameModeId, map: MapId): OngoingGame {
        val connector: GameServerConnector by inject()
        val matchBootSpec = if (modeId == GameModeIds.EXTRACTION) {
            buildExtractionBootSpec(map)
        } else {
            null
        }
        showPregameWipeMessage()
        val wipeResult = connector.pregameWipe(modeId, map.id, matchBootSpec)
        wipeResult.getOrThrow()
        showPrepareGameMessage()
        val ongoingGame = connector.prepareGame(
            modeId = modeId,
            attackPlayers = if (modeId == GameModeIds.EXTRACTION) emptyList() else teamManager.attackTeam,
            defensePlayers = if (modeId == GameModeIds.EXTRACTION) emptyList() else teamManager.defenseTeam,
            spectatorPlayers = matchBootSpec?.roster?.spectators ?: teamManager.spectatorsTeam,
            matchBootSpec = matchBootSpec,
        ).getOrThrow()
        val ctfMatchId = ongoingGame.gameId
        currentCtfMatchId = ctfMatchId
        returnToLobbyService.registerMatch(
            matchId = ctfMatchId,
            players = ongoingGame.players.map { it.uuid },
            timeoutMs = null,
        )
        showGamePreparedMessage()
        queueLobbySpawnTeleportBeforeCtf(ongoingGame.players.map { it.uuid })
        gameStatus = SvoGameStatus.InGame(ongoingGame)
        delay(800)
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
                            squadId = squadId,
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
                    squadId = squadId,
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
        val used = existing.map { it.squadId ?: it.id }.toSet()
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
    private fun queueLobbySpawnTeleportBeforeCtf(uuids: Collection<UUID>) {
        val prefix = RedisPaths.DUEL_LOBBY_SPAWN_TELEPORT_PREFIX
        uuids.distinct().forEach { uuid ->
            try {
                jedisHolder.pooled().setex("$prefix$uuid", 120, "1")
            } catch (e: Exception) {
                logger.warn("CTF pre-start lobby spawn teleport flag: {}", e.message)
            }
        }
    }

    fun finishGame(gameFinishedResponse: GameFinishedResponse) {
        currentCtfMatchId?.let { matchId ->
            returnToLobbyService.completeMatch(
                matchId = matchId,
                fallbackPlayers = gameFinishedResponse.game.players.map { it.uuid },
                reason = "ctf finished",
            )
            currentCtfMatchId = null
        } ?: sendParticipantsToLobby(gameFinishedResponse.game.players)
        gameStatus = SvoGameStatus.Idle()
        runBlocking {
            delay(7.seconds)
        }
        showGameFinishedMessage(gameFinishedResponse.winner)
    }

    fun getStatus(): SvoGameStatus {
        return gameStatus
    }

    fun updateGameStatus(newStatus: SvoGameStatus) {
        gameStatus = newStatus
    }

    fun showGameFinishedMessage(wonTeam: SvoTeam?) {
        lobbyServer.playersConnected.forEach { p ->
            val titleText = Component.translatable("messages.game-finished.title").color(NamedTextColor.GOLD)
            val subtitleText = if (wonTeam != null) {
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

    fun showDuelFinishedMessage(players: Iterable<Player>, winnerDisplayName: String) {
        val winnerName = Component.text(winnerDisplayName)
        players.forEach { p ->
            val titleText = Component.translatable("messages.duel.finished.title").color(NamedTextColor.GOLD)
            val subtitleText = Component.translatable("messages.duel.finished.subtitle", winnerName)
                .color(NamedTextColor.YELLOW)
            p.showTitle(Title.title(titleText, subtitleText))
        }
    }

    fun isIdle() = gameStatus is SvoGameStatus.Idle
    fun isInGame() = gameStatus is SvoGameStatus.InGame

    // Новое: отмена текущей подготовки/игры
    fun cancelGame(): Boolean {
        return when (val status = gameStatus) {
            is SvoGameStatus.PreparingGame -> {
                startGameJob?.cancel()
                startGameJob = null
                gameStatus = SvoGameStatus.Idle()
                showGameCancelledMessage()
                true
            }
            is SvoGameStatus.InGame -> {
                val ongoing = status.ongoingGame
                currentCtfMatchId?.let { matchId ->
                    returnToLobbyService.completeMatch(
                        matchId = matchId,
                        fallbackPlayers = ongoing.players.map { it.uuid },
                        reason = "ctf cancelled",
                    )
                    currentCtfMatchId = null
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
     * Перенос на сервер лобби (имя лобби из конфига) — CTF, дуэли Spatia и т.д.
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
            val pitPublisher: DuelPitRegionPublisher by inject()
            pitPublisher.publishPitRegionIfEnabled()
            val duelLeaderboardPublisher: DuelLeaderboardPublisher by inject()
            duelLeaderboardPublisher.publishConfig()
            duelLeaderboardPublisher.publishSnapshot()
            val duelRedis: DuelRedisSubscriber by inject()
            duelRedis.start()
            val spatiaPoller: SpatiaEventPoller by inject()
            spatiaPoller.start()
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
