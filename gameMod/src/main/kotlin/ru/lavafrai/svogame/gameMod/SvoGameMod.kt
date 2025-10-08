package ru.lavafrai.svogame.gameMod

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.event.server.ServerStartedEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import net.minecraftforge.fml.event.lifecycle.FMLDedicatedServerSetupEvent
import net.minecraftforge.fml.loading.FMLEnvironment
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.Logger

@Mod(SvoGameMod.MOD_ID)
class SvoGameMod {
    val gameModScope = CoroutineScope(Dispatchers.Default)
    lateinit var gameController: GameController

    init {
        MinecraftForge.EVENT_BUS.register(this)
    }


    @SubscribeEvent
    fun onServerStarted(event: ServerStartedEvent) {
        if (FMLEnvironment.dist == Dist.DEDICATED_SERVER) {
            logger.info("[$MOD_ID] Mod running on Dedicated Server, initializing GameController")
            gameController = GameController(this, event.server)
        } else {
            logger.info("[$MOD_ID] Mod is not running on Dedicated Server, skipping GameController initialization")
        }
    }

    companion object {
        const val MOD_ID: String = "svocraft"
        private val logger: Logger = LogManager.getLogger(MOD_ID)

        @Mod.EventBusSubscriber(modid = MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
        object ModBusEvents {
            @JvmStatic
            @SubscribeEvent
            fun onDedicatedServerSetup(event: FMLDedicatedServerSetupEvent) {
                logger.info("[$MOD_ID] Сервер стартует: мод инициализирован на стороне сервера")
            }
        }
    }
}
