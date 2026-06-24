package ru.lavafrai.svogame.gameMod.common.restarter

import com.mojang.logging.LogUtils
import net.minecraft.server.MinecraftServer
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig

/** Restart adapter; lifecycle ownership remains with the bootstrap runtime. */
class NaiveServerRestarter(
    private val config: ServerConfig,
    private val server: MinecraftServer,
) : ServerRestarter {
    private val logger = LogUtils.getLogger()

    init {
        logger.info("ServerRestarter initialized with command: '${config.restartParam}'")
    }

    override fun requestRestart() {
        server.halt(false)
    }
}
