package ru.lavafrai.svogame.velocity

import com.google.inject.Inject
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent
import com.velocitypowered.api.plugin.Plugin
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import com.velocitypowered.api.proxy.server.RegisteredServer
import redis.clients.jedis.JedisPooled
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.consumeEach
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.title.Title
import net.kyori.adventure.translation.GlobalTranslator
import net.kyori.adventure.translation.TranslationStore
import net.kyori.adventure.util.UTF8ResourceBundleControl
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.configs.SvoVelocityConfig
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.game.status.SvoGameStatus
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.velocity.command.SvoVelocityCommands
import ru.lavafrai.svogame.velocity.connector.GameServerConnector
import ru.lavafrai.svogame.velocity.connector.GameServerEvent
import ru.lavafrai.svogame.velocity.di.velocityModule
import ru.lavafrai.svogame.velocity.util.tryToLoadConfig
import java.util.*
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
    val pluginScope = CoroutineScope(Dispatchers.Default)

    // Job текущего запуска/подготовки игры, чтобы можно было отменить
    private var startGameJob: Job? = null

    init {
        val config = try { tryToLoadConfig() } catch (e: Throwable) { server.shutdown(); throw e }
        val module = module {
            single<SvoVelocityPlugin> { this@SvoVelocityPlugin }
            single<Logger> { this@SvoVelocityPlugin.logger }
            single<ProxyServer> { this@SvoVelocityPlugin.server }
            single<SvoVelocityConfig> { config }
            single<JedisPooled> { JedisPooled(config.redisUrl) }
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

    @Subscribe
    fun onProxyInitialization(event: ProxyInitializeEvent) {
        val config: SvoVelocityConfig by inject()
        logger.info("Initializing SvoVelocityPlugin version ${BuildConstants.VERSION}")
        lobbyServer = findServerByName(config.lobbyServerName)
        gameServer = findServerByName(config.gameServerName)

        initTranslations()

        server.eventManager.register(this, SvoVelocityPluginListener(this))

        try {
            SvoPlaceholderExpansion(teamManager).register()
            logger.info("MiniPlaceholders expansion registered")
        } catch (e: NoClassDefFoundError) {
            logger.warn("MiniPlaceholders not found, skipping placeholder expansion registration")
        }

        commands.register()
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
        if (getStatus() is SvoGameStatus.InGame) {
            val ongoingGame = (getStatus() as SvoGameStatus.InGame).ongoingGame
            val playerInGame = ongoingGame.players.any { it.uuid == player.uniqueId }
            if (playerInGame) {
                return gameServer
            }
        }
        return lobbyServer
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
        showGamePreparedMessage()
        ongoingGame.players.forEach {
            val player = lobbyServer.playersConnected.firstOrNull { p -> p.uniqueId == it.uuid } ?: return@forEach
            player.createConnectionRequest(gameServer).fireAndForget()
        }
        return ongoingGame
    }

    fun finishGame(gameFinishedResponse: GameFinishedResponse) {
        gameFinishedResponse.game.players.forEach {
            val player = gameServer.playersConnected.firstOrNull { p -> p.uniqueId == it.uuid } ?: return@forEach
            player.createConnectionRequest(lobbyServer).fireAndForget()
        }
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
                ongoing.players.forEach { pl ->
                    val player = gameServer.playersConnected.firstOrNull { p -> p.uniqueId == pl.uuid } ?: return@forEach
                    player.createConnectionRequest(lobbyServer).fireAndForget()
                }
                gameStatus = SvoGameStatus.Idle()
                showGameCancelledMessage()
                true
            }
            else -> false
        }
    }
}
