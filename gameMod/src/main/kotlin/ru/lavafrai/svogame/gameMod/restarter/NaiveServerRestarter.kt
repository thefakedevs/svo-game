package ru.lavafrai.svogame.gameMod.restarter

import com.mojang.logging.LogUtils
import net.minecraft.server.MinecraftServer
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.event.server.ServerStoppedEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.config.ServerConfig

class NaiveServerRestarter(
    val config: ServerConfig,
    val server: MinecraftServer,
): ServerRestarter {
    var waitsRestart = false
    val logger = LogUtils.getLogger()

    init {
        logger.info("ServerRestarter initialized with command: '${config.restartParam}'")
        MinecraftForge.EVENT_BUS.register(this)
    }

    override fun requestRestart() {
        waitsRestart = true
        server.halt(false)
    }

    private fun restartServer() {
        val restartCommand: String = config.restartParam
        if (restartCommand.isBlank()) {
            logger.error("Failed to restart: Restart command cannot be empty")
        } else {
            try {
                val builder = ProcessBuilder(restartCommand)
                builder.start()
            } catch (e: Exception) {
                logger.error("Failed to execute restart command: ${e.message}")
                e.printStackTrace()
            }
        }
    }

    @SubscribeEvent
    fun onServerStopped(event: ServerStoppedEvent) {
        if (waitsRestart) {
            logger.info("Server is stopping, executing restart command...")
            restartServer()
        }
    }
}