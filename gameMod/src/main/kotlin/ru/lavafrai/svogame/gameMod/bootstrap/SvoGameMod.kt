package ru.lavafrai.svogame.gameMod.bootstrap

import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.event.server.ServerAboutToStartEvent
import net.minecraftforge.event.server.ServerStartedEvent
import net.minecraftforge.event.server.ServerStoppedEvent
import net.minecraftforge.eventbus.api.IEventBus
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import net.minecraftforge.fml.event.lifecycle.FMLDedicatedServerSetupEvent
import net.minecraftforge.fml.loading.FMLEnvironment
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.Logger
import org.koin.core.context.stopKoin
import ru.lavafrai.svogame.gameMod.bootstrap.commands.CommandManager
import ru.lavafrai.svogame.gameMod.bootstrap.controllers.MatchController
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.common.config.loadConfig
import ru.lavafrai.svogame.gameMod.common.map.CommonMapGameRules
import ru.lavafrai.svogame.gameMod.common.moderate.ModeratorListener
import ru.lavafrai.svogame.gameMod.common.network.SvoGameNetwork
import ru.lavafrai.svogame.gameMod.ctf.content.CtfContent
import ru.lavafrai.svogame.gameMod.ctf.mode.CtfMode
import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryNetwork
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.shared.modes.GameModeRegistry
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.svoex.mode.ExtractionMode
import ru.lavafrai.svogame.gameMod.common.map.network.CommonMapNetwork
import ru.lavafrai.svogame.gameMod.svoex.network.SvoexSpectatorNetwork
import thedarkcolour.kotlinforforge.forge.MOD_CONTEXT

/** Forge composition root: it wires mode-owned content and runtime adapters, but owns no mode rules. */
@Mod(SvoGameIds.MOD_ID)
class SvoGameMod {
    private var matchController: MatchController? = null
    private var commandManager: CommandManager? = null
    private var moderatorListener: ModeratorListener? = null

    init {
        @Suppress("DEPRECATION", "REMOVAL")
        val modBus: IEventBus = MOD_CONTEXT.getKEventBus()

        CtfContent.register(modBus)
        SvoexContent.register(modBus)
        SvoGameNetwork.register()
        CommonMapGameRules.register()
        CtfBoundaryNetwork.register()
        SvoexSpectatorNetwork.register()
        CommonMapNetwork.register()
        GameModeRegistry.register(CtfMode)
        logger.info("${ExtractionMode.LOG_PREFIX} Registering extraction mode")
        GameModeRegistry.register(ExtractionMode)

        MinecraftForge.EVENT_BUS.register(this)
        commandManager = CommandManager().also(MinecraftForge.EVENT_BUS::register)
        if (FMLEnvironment.dist == Dist.CLIENT) {
            modBus.register(ClientSetup)
        }
        ModListeners.register()
    }

    @SubscribeEvent
    fun onServerAboutToStart(event: ServerAboutToStartEvent) {
        val config = loadConfig() ?: run {
            logger.error("[$MOD_ID] Failed to load config, disabling runtime")
            setRuntimeEnabled(false)
            ActiveModeGuard.setIdle()
            return
        }
        if (!shouldEnableRuntime(config, event.server.isDedicatedServer)) {
            logger.info("[$MOD_ID] Runtime disabled (enabled=${config.enabled}, dedicated=${event.server.isDedicatedServer})")
            setRuntimeEnabled(false)
            ActiveModeGuard.setIdle()
            return
        }

        if (matchController != null) {
            logger.warn("[$MOD_ID] Runtime is already attached to a server; ignoring duplicate start event")
            return
        }

        setRuntimeEnabled(true)
        logger.info("[$MOD_ID] Initializing MatchController (dist=${FMLEnvironment.dist})")
        matchController = MatchController(event.server)
        moderatorListener = ModeratorListener { isRuntimeEnabled() }.also(MinecraftForge.EVENT_BUS::register)
    }

    @SubscribeEvent
    fun onServerStarted(event: ServerStartedEvent) {
        val controller = matchController ?: return
        if (controller.server !== event.server) return

        controller.onServerStarting()
    }

    @SubscribeEvent
    fun onServerStopped(event: ServerStoppedEvent) {
        val controller = matchController ?: return
        if (controller.server !== event.server) return

        moderatorListener?.let(MinecraftForge.EVENT_BUS::unregister)
        moderatorListener = null
        controller.closeRuntimeAccess()
        matchController = null
        setRuntimeEnabled(false)
        ActiveModeGuard.setIdle()
        stopKoin()
        logger.info("[$MOD_ID] Cleared server-scoped runtime wiring")
    }

    companion object {
        const val MOD_ID: String = SvoGameIds.MOD_ID
        @Volatile private var runtimeEnabled: Boolean = false
        private val logger: Logger = LogManager.getLogger(MOD_ID)

        @JvmStatic
        fun isRuntimeEnabled(): Boolean = runtimeEnabled

        private fun setRuntimeEnabled(enabled: Boolean) {
            runtimeEnabled = enabled
        }

        private fun shouldEnableRuntime(config: ServerConfig, dedicatedServer: Boolean): Boolean {
            if (!config.enabled) return false
            if (config.autoDisableInSingleplayer && !dedicatedServer && !config.singleplayerDevelopment) return false
            return true
        }

        @Mod.EventBusSubscriber(modid = SvoGameIds.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
        object ModBusEvents {
            @JvmStatic
            @SubscribeEvent
            fun onDedicatedServerSetup(event: FMLDedicatedServerSetupEvent) {
                logger.info("[$MOD_ID] Сервер стартует: мод инициализирован на стороне сервера")
            }
        }
    }
}
