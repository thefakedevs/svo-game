package ru.lavafrai.svogame.velocity

import com.google.inject.Inject
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent
import com.velocitypowered.api.plugin.Plugin
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import com.velocitypowered.api.proxy.server.RegisteredServer
import models.game.status.SvoGameStatus
import net.kyori.adventure.key.Key
import net.kyori.adventure.translation.GlobalTranslator
import net.kyori.adventure.translation.TranslationStore
import net.kyori.adventure.util.UTF8ResourceBundleControl
import org.slf4j.Logger
import ru.lavafrai.svogame.velocity.command.SvoVelocityCommands
import java.util.*

@Plugin(
    id = "svo-velocity-plugin",
    name = "svo-velocity-plugin",
    version = BuildConstants.VERSION
)
class SvoVelocityPlugin @Inject constructor(
    val server: ProxyServer,
    val logger: Logger,
) {
    private var gameStatus: SvoGameStatus = SvoGameStatus.Idle()
    val teamManager = TeamManager()
    val commands = SvoVelocityCommands(this)

    lateinit var lobbyServer: RegisteredServer
    lateinit var gameServer: RegisteredServer

    @Subscribe
    fun onProxyInitialization(event: ProxyInitializeEvent) {
        logger.info("Initializing SvoVelocityPlugin version ${BuildConstants.VERSION}")
        lobbyServer = findServerByName(LOBBY_SERVER_NAME)
        gameServer = findServerByName(GAME_SERVER_NAME)

        initTranslations()

        server.eventManager.register(this, SvoVelocityPluginListener(this))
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
        return lobbyServer
    }

    fun getStatus(): SvoGameStatus {
        return gameStatus
    }

    fun isIdle() = gameStatus is SvoGameStatus.Idle
    fun isInGame() = gameStatus is SvoGameStatus.InGame

    companion object {
        const val LOBBY_SERVER_NAME = "lobby"
        const val GAME_SERVER_NAME = "game"
    }
}
