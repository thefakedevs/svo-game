package ru.lavafrai.svogame.gameMod.core

import net.minecraftforge.common.MinecraftForge
import com.mojang.logging.LogUtils
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionAuthoringListener
import ru.lavafrai.svogame.gameMod.mc.entity.FlagListener

/**
 * Unified listener registry.
 * All logic that listens to Forge events should be wired up here.
 */
object ModListeners {
    private val logger = LogUtils.getLogger()

    fun register() {
        logger.info("[SVOEX] Registering static Forge listeners")
        MinecraftForge.EVENT_BUS.register(this)
        MinecraftForge.EVENT_BUS.register(FlagListener)
        logger.info("[SVOEX] Listener registered: FlagListener")
        MinecraftForge.EVENT_BUS.register(TestModeListener)
        logger.info("[SVOEX] Listener registered: TestModeListener")
        MinecraftForge.EVENT_BUS.register(ExtractionAuthoringListener)
        logger.info("[SVOEX] Listener registered: ExtractionAuthoringListener")
    }
}

