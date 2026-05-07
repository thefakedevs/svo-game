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
import ru.lavafrai.svogame.velocity.backend.SquadMembershipCache
import ru.lavafrai.svogame.shared.redis.RedisPaths
import java.util.*
import kotlin.jvm.optionals.getOrNull
import kotlin.time.Duration.Companion.seconds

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
        startGameJob = pluginScope.launch {
            try {
                gameStatus = SvoGameStatus.PreparingGame()
                val game = gameInitializationSequence(map)
                gameStatus = SvoGameStatus.InGame(game)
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

    suspend fun gameInitializationSequence(map: MapId): OngoingGame {
        val connector: GameServerConnector by inject()
        showPregameWipeMessage()
        val wipeResult = connector.pregameWipe(map.id)
        wipeResult.getOrThrow()
        showPrepareGameMessage()
        val ongoingGame = connector.prepareGame(
            attackPlayers = teamManager.attackTeam,
            defensePlayers = teamManager.defenseTeam,
            spectatorPlayers = teamManager.spectatorsTeam,
        ).getOrThrow()
        val ctfMatchId = UUID.randomUUID()
        currentCtfMatchId = ctfMatchId
        returnToLobbyService.registerMatch(
            matchId = ctfMatchId,
            players = ongoingGame.players.map { it.uuid },
            timeoutMs = null,
        )
        showGamePreparedMessage()
        queueLobbySpawnTeleportBeforeCtf(ongoingGame.players.map { it.uuid })
        delay(800)
        ongoingGame.players.forEach {
            val player = lobbyServer.playersConnected.firstOrNull { p -> p.uniqueId == it.uuid } ?: return@forEach
            player.createConnectionRequest(gameServer).fireAndForget()
        }
        return ongoingGame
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
