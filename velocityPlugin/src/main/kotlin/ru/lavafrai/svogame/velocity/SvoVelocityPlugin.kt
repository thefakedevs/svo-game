package ru.lavafrai.svogame.velocity

import com.google.common.eventbus.EventBus
import com.google.inject.AbstractModule
import com.google.inject.Inject
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.player.PlayerChooseInitialServerEvent
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent
import com.velocitypowered.api.plugin.Plugin
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import com.velocitypowered.api.proxy.server.RegisteredServer
import models.PlayerId
import net.kyori.adventure.text.Component
import org.slf4j.Logger
import java.util.concurrent.TimeUnit
import kotlin.enums.enumEntries

@Plugin(
    id = "svo-velocity-plugin",
    name = "svo-velocity-plugin",
    version = BuildConstants.VERSION
)
class SvoVelocityPlugin @Inject constructor(
    val server: ProxyServer,
    val logger: Logger,
) {
    lateinit var lobbyServer: RegisteredServer

    @Subscribe
    fun onProxyInitialization(event: ProxyInitializeEvent) {
        logger.info("Initializing SvoVelocityPlugin version ${BuildConstants.VERSION}")
        lobbyServer = findServerByName(LOBBY_SERVER_NAME)

        server.eventManager.register(this, SvoVelocityPluginListener(this))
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

    companion object {
        const val LOBBY_SERVER_NAME = "lobby"
        const val GAME_SERVER_NAME = "game"
    }
}

class SvoVelocityPluginListener(
    val plugin: SvoVelocityPlugin,
) {
    @Subscribe
    fun playerChooseInitialServerEvent(event: PlayerChooseInitialServerEvent) {
        event.setInitialServer(plugin.selectPlayerInitialServer(event.player))
    }
}