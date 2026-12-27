package ru.lavafrai.svogame.gameMod.bootstrap

import net.neoforged.neoforge.common.NeoForge
import com.mojang.logging.LogUtils
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerListener
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlockEvents

/**
 * Unified listener registry.
 * All logic that listens to NeoForge events should be wired up here.
 */
object ModListeners {
    private val logger = LogUtils.getLogger()

    fun register() {
        logger.info("[SVOEX] Registering static NeoForge listeners")
        NeoForge.EVENT_BUS.register(IndexedBlockEvents)
        logger.info("[SVOEX] Listener registered: IndexedBlockEvents")
        NeoForge.EVENT_BUS.register(TestModeListener)
        logger.info("[SVOEX] Listener registered: TestModeListener")
        NeoForge.EVENT_BUS.register(CommonMapMarkerListener)
        logger.info("Listener registered: CommonMapMarkerListener")
    }
}
