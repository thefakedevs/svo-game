package ru.lavafrai.svogame.gameMod.bootstrap

import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.item.ItemProperties
import net.minecraft.resources.ResourceLocation
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent
import ru.lavafrai.svogame.gameMod.common.map.network.MapHotkeyPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapHotkeyDeniedPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportReply
import ru.lavafrai.svogame.gameMod.common.moderate.ModerationState
import net.neoforged.neoforge.event.level.LevelEvent
import net.neoforged.neoforge.client.event.EntityRenderersEvent
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent
import org.slf4j.LoggerFactory
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.ctf.client.CtfBoundaryHud
import ru.lavafrai.svogame.gameMod.trigger.client.TriggerHud
import ru.lavafrai.svogame.gameMod.trigger.TriggerHudPacket
import ru.lavafrai.svogame.gameMod.ctf.content.CtfContent
import ru.lavafrai.svogame.gameMod.ctf.entity.model.FlagEntityModel
import ru.lavafrai.svogame.gameMod.ctf.entity.renderer.FlagEntityRenderer
import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryNetwork
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.svoex.client.SvoexGeoBlockRenderer
import ru.lavafrai.svogame.gameMod.svoex.client.SvoexSpectatorHud
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapClient
import ru.lavafrai.svogame.gameMod.common.client.compass.CompassHud
import ru.lavafrai.svogame.gameMod.common.map.network.CompassPacket
import ru.lavafrai.svogame.gameMod.common.client.lobby.PresetArtClient
import ru.lavafrai.svogame.gameMod.common.network.PicturePacket
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapClientState
import ru.lavafrai.svogame.gameMod.common.client.map.MapTablet
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapScreen
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapImageClient
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.svoex.item.DogTagData
import ru.lavafrai.svogame.gameMod.common.map.network.CommonMapNetwork
import ru.lavafrai.svogame.gameMod.svoex.network.SvoexSpectatorNetwork

object ClientSetup {
    private val LOGGER = LoggerFactory.getLogger("svocraft/ClientSetup")

    @SubscribeEvent
    fun registerRenderers(event: EntityRenderersEvent.RegisterRenderers) {
        LOGGER.info("Registering FlagEntity renderer")

        event.registerEntityRenderer(
            CtfContent.FLAG.get(),
            ::FlagEntityRenderer
        )
        event.registerBlockEntityRenderer(
            SvoexContent.GEO_INDEXED_BLOCK_ENTITY.get(),
            ::SvoexGeoBlockRenderer,
        )
    }

    @SubscribeEvent
    fun registerLayerDefinitions(event: EntityRenderersEvent.RegisterLayerDefinitions) {
        event.registerLayerDefinition(FlagEntityModel.LAYER_LOCATION, FlagEntityModel::createBodyLayer)
    }

    @SubscribeEvent
    fun registerKeys(event: RegisterKeyMappingsEvent) {
        event.register(CommonMapClient.key)
        event.register(CompassHud.key)
    }

    @SubscribeEvent
    fun onClientSetup(event: FMLClientSetupEvent) {
        event.enqueueWork {
            NeoForge.EVENT_BUS.register(CommonMapClient)
            NeoForge.EVENT_BUS.register(CompassHud)
            CompassPacket.client = CompassHud::update
            if (PicturePacket.ownedByGame) {
                NeoForge.EVENT_BUS.register(PresetArtClient)
                PicturePacket.onClient = PresetArtClient::receive
            }
            NeoForge.EVENT_BUS.register(MapTablet)
            MapHotkeyPacket.closeScreen = CommonMapClient::close
            MapHotkeyDeniedPacket.deniedScreen = CommonMapClient::denied
            MapTeleportReply.onClient = { reply ->
                (Minecraft.getInstance().screen as? CommonMapScreen)?.teleportReply(reply)
            }
            NeoForge.EVENT_BUS.register(TriggerHud)
            TriggerHudPacket.client = TriggerHud::update
            NeoForge.EVENT_BUS.register(CtfBoundaryHud)
            NeoForge.EVENT_BUS.register(SvoexSpectatorHud)
            // A proxy can replace the world or player without disconnecting the client.
            NeoForge.EVENT_BUS.addListener(LevelEvent.Unload::class.java) {
                if (it.level.isClientSide) {
                    // Velocity can keep the connection. Clear only the outgoing world, synchronously,
                    // before Minecraft installs its replacement. A same-level respawn only clones the player.
                    if (it.level === Minecraft.getInstance().level) {
                        PresetArtClient.clear()
                        CompassHud.reset()
                        CommonMapClient.endSession()
                        CommonMapClientState.reset()
                    }
                    ModerationState.clientEnabled = false
                    CtfBoundaryHud.reset()
                    TriggerHud.reset()
                }
            }
            NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.Clone::class.java) {
                CompassHud.reset()
                CtfBoundaryHud.reset()
                MapTablet.endSession()
            }
            NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingIn::class.java) { CtfBoundaryHud.reset() }
            NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut::class.java) {
                CompassHud.reset()
                PresetArtClient.clear()
                ModerationState.clientEnabled = false
                CtfBoundaryHud.reset()
                TriggerHud.reset()
                SvoexSpectatorHud.reset()
                CommonMapClient.endSession()
                CommonMapClientState.reset()
            }
            CtfBoundaryNetwork.registerClientHandler(CtfBoundaryHud::update)
            SvoexSpectatorNetwork.registerClientHandler(SvoexSpectatorHud::update)
            CommonMapNetwork.registerClientHandlers(
                open = CommonMapClient::open,
                definition = CommonMapClientState::applyDefinition,
                markers = CommonMapClientState::applyMarkers,
                limits = CommonMapClientState::applyLimits,
                imageBegin = CommonMapImageClient::begin,
                imageChunk = CommonMapImageClient::chunk,
                imageEnd = CommonMapImageClient::end,
            )
            registerDogTagProperties()
        }
    }

    private fun registerDogTagProperties() {
        ItemProperties.register(SvoexContent.DOG_TAG.get(), ResourceLocation.fromNamespaceAndPath(SvoGameIds.SVOEX_ID, "dog_tag_state")) { stack, _, _, _ ->
            when (dogTagRenderState(stack)) {
                DogTagRenderState.NORMAL -> 0.0f
                DogTagRenderState.TEAMMATE -> 0.1f
                DogTagRenderState.OFFLINE -> 0.2f
                DogTagRenderState.UNKNOWN -> 0.3f
                DogTagRenderState.SQUAD_WIPE -> 0.4f
            }
        }
    }

    private fun dogTagRenderState(stack: net.minecraft.world.item.ItemStack): DogTagRenderState {
        val data = DogTagData.from(stack)
        return when {
            data.allowsRevive -> DogTagRenderState.OFFLINE
            data.ownerUuid == null -> DogTagRenderState.UNKNOWN
            data.isSquadWipe -> DogTagRenderState.SQUAD_WIPE
            isLocalSquadDogTag(stack) -> DogTagRenderState.TEAMMATE
            else -> DogTagRenderState.NORMAL
        }
    }

    private fun isLocalSquadDogTag(stack: net.minecraft.world.item.ItemStack): Boolean {
        val tagTeamId = DogTagData.from(stack).teamId ?: return false
        val player = Minecraft.getInstance().player ?: return false
        val teamName = player.scoreboard.getPlayersTeam(player.scoreboardName)?.name ?: return false
        return TeamManager.extractionSquadIdFromTeamName(teamName) == tagTeamId
    }

    private enum class DogTagRenderState {
        NORMAL,
        TEAMMATE,
        OFFLINE,
        UNKNOWN,
        SQUAD_WIPE,
    }
}
