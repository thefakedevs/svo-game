package ru.lavafrai.svogame.gameMod.bootstrap

import net.minecraft.server.level.ServerPlayer
import net.neoforged.api.distmarker.Dist
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent
import net.neoforged.neoforge.event.server.ServerStartedEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.bus.api.IEventBus
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.InterModComms
import net.neoforged.fml.ModContainer
import net.neoforged.fml.config.ModConfig
import ru.lavafrai.svogame.gameMod.trigger.client.TriggerHudSettings
import net.neoforged.fml.common.Mod
import net.neoforged.fml.event.lifecycle.InterModEnqueueEvent
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import ru.lavafrai.svogame.gameMod.common.network.PicturePacket
import ru.lavafrai.svogame.gameMod.ctf.listeners.VelocitabName
import ru.lavafrai.svogame.gameMod.common.map.network.MapHotkeyPacket
import ru.lavafrai.svogame.gameMod.common.map.network.CompassPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportRequest
import net.neoforged.fml.loading.FMLEnvironment
import org.apache.logging.log4j.LogManager
import org.apache.logging.log4j.Logger
import org.koin.core.context.stopKoin
import ru.lavafrai.svogame.gameMod.bootstrap.commands.CommandManager
import ru.lavafrai.svogame.gameMod.trigger.TriggerMode
import ru.lavafrai.svogame.gameMod.trigger.TriggerHudPacket
import ru.lavafrai.svogame.gameMod.bootstrap.controllers.MatchController
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.common.config.loadConfig
import ru.lavafrai.svogame.gameMod.common.map.CommonMapGameRules
import ru.lavafrai.svogame.gameMod.common.map.CommonMapContent
import ru.lavafrai.svogame.gameMod.common.map.PlayerMapMarkerRegistry
import ru.lavafrai.svogame.gameMod.common.moderate.ModeratorListener
import ru.lavafrai.svogame.gameMod.common.moderate.ModerationState
import ru.lavafrai.svogame.gameMod.common.moderate.ModeratorManager
import ru.lavafrai.svogame.gameMod.common.network.SvoGameNetwork
import ru.lavafrai.svogame.gameMod.ctf.content.CtfContent
import ru.lavafrai.svogame.gameMod.ctf.mode.CtfMode
import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryNetwork
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.shared.modes.GameModeRegistry
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.svoex.mode.ExtractionMode
import ru.lavafrai.svogame.gameMod.common.map.network.CommonMapNetwork
import ru.lavafrai.svogame.gameMod.svoex.network.SvoexSpectatorNetwork
import java.util.function.Function

/** NeoForge composition root: it wires mode-owned content and runtime adapters, but owns no mode rules. */
@Mod(SvoGameIds.MOD_ID)
class SvoGameMod(modBus: IEventBus, container: ModContainer) {
    private var matchController: MatchController? = null
    private var commandManager: CommandManager? = null
    private var moderatorListener: ModeratorListener? = null

    init {
        CtfContent.register(modBus)
        CommonMapContent.register(modBus)
        SvoexContent.register(modBus)
        SvoGameNetwork.register(modBus)
        modBus.addListener(RegisterPayloadHandlersEvent::class.java, VelocitabName::register)
        modBus.addListener(RegisterPayloadHandlersEvent::class.java, MapHotkeyPacket::register)
        modBus.addListener(RegisterPayloadHandlersEvent::class.java, CompassPacket::register)
        modBus.addListener(RegisterPayloadHandlersEvent::class.java, MapTeleportRequest::register)
        modBus.addListener(RegisterPayloadHandlersEvent::class.java, PicturePacket::register)
        modBus.addListener<InterModEnqueueEvent> {
            InterModComms.sendTo(MOD_ID, "playerrevive_compat", "svo_team_id") {
                Function<ServerPlayer, String?> { player -> SvoTeamResolver.resolve(player).teamId }
            }
        }
        CommonMapGameRules.register()
        CtfBoundaryNetwork.register()
        ModerationState.register()
        SvoexSpectatorNetwork.register()
        CommonMapNetwork.register()
        TriggerHudPacket.register(modBus)
        GameModeRegistry.register(CtfMode)
        GameModeRegistry.register(TriggerMode)
        logger.info("${ExtractionMode.LOG_PREFIX} Registering extraction mode")
        GameModeRegistry.register(ExtractionMode)

        NeoForge.EVENT_BUS.register(this)
        commandManager = CommandManager().also(NeoForge.EVENT_BUS::register)
        if (FMLEnvironment.dist == Dist.CLIENT) {
            container.registerConfig(ModConfig.Type.CLIENT, TriggerHudSettings.spec, "svo-trigger-client.toml")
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
        PlayerMapMarkerRegistry.configure(config.mapMarkers)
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
        moderatorListener = ModeratorListener().also(NeoForge.EVENT_BUS::register)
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

        moderatorListener?.let(NeoForge.EVENT_BUS::unregister)
        moderatorListener = null
        ModeratorManager.clear()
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
    }
}
