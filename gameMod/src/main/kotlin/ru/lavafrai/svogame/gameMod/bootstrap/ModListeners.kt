package ru.lavafrai.svogame.gameMod.bootstrap

import net.minecraftforge.common.MinecraftForge
import com.mojang.logging.LogUtils
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerListener
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlockEvents

/**
 * Unified listener registry.
 * All logic that listens to Forge events should be wired up here.
 */
object ModListeners {
    private val logger = LogUtils.getLogger()

    fun register() {
        logger.info("[SVOEX] Registering static Forge listeners")
        MinecraftForge.EVENT_BUS.register(this)
        MinecraftForge.EVENT_BUS.register(IndexedBlockEvents)
        logger.info("[SVOEX] Listener registered: IndexedBlockEvents")
        MinecraftForge.EVENT_BUS.register(TestModeListener)
        logger.info("[SVOEX] Listener registered: TestModeListener")
        MinecraftForge.EVENT_BUS.register(CommonMapMarkerListener)
        logger.info("[SVOEX] Listener registered: CommonMapMarkerListener")
    }
}
