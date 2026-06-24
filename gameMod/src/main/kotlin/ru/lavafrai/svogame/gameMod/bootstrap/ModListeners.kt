package ru.lavafrai.svogame.gameMod.bootstrap

import net.minecraftforge.common.MinecraftForge
import com.mojang.logging.LogUtils

/**
 * Unified listener registry.
 * All logic that listens to Forge events should be wired up here.
 */
object ModListeners {
    private val logger = LogUtils.getLogger()

    fun register() {
        logger.info("[SVOEX] Registering static Forge listeners")
        MinecraftForge.EVENT_BUS.register(this)
        MinecraftForge.EVENT_BUS.register(TestModeListener)
        logger.info("[SVOEX] Listener registered: TestModeListener")
    }
}
