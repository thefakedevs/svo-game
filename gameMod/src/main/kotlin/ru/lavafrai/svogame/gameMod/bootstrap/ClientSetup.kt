package ru.lavafrai.svogame.gameMod.bootstrap

import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.item.ItemProperties
import net.minecraft.resources.ResourceLocation
import net.minecraft.client.renderer.entity.EntityRenderers
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.client.event.EntityRenderersEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent
import org.slf4j.LoggerFactory
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.ctf.client.CtfBoundaryHud
import ru.lavafrai.svogame.gameMod.ctf.content.CtfContent
import ru.lavafrai.svogame.gameMod.ctf.entity.model.FlagEntityModel
import ru.lavafrai.svogame.gameMod.ctf.entity.renderer.FlagEntityRenderer
import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryNetwork
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.svoex.client.SvoexGeoBlockRenderer
import ru.lavafrai.svogame.gameMod.svoex.client.SvoexSpectatorHud
import ru.lavafrai.svogame.gameMod.svoex.client.map.ExtractionMapClient
import ru.lavafrai.svogame.gameMod.svoex.client.map.ExtractionMapClientState
import ru.lavafrai.svogame.gameMod.svoex.client.map.ExtractionMapImageClient
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.svoex.item.DogTagData
import ru.lavafrai.svogame.gameMod.svoex.network.ExtractionMapNetwork
import ru.lavafrai.svogame.gameMod.svoex.network.SvoexSpectatorNetwork

@Mod.EventBusSubscriber(modid = SvoGameIds.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = [Dist.CLIENT])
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
    fun onClientSetup(event: FMLClientSetupEvent) {
        event.enqueueWork {
            CtfBoundaryNetwork.registerClientHandler(CtfBoundaryHud::update)
            SvoexSpectatorNetwork.registerClientHandler(SvoexSpectatorHud::update)
            ExtractionMapNetwork.registerClientHandlers(
                open = ExtractionMapClient::open,
                definition = ExtractionMapClientState::applyDefinition,
                markers = ExtractionMapClientState::applyMarkers,
                imageBegin = ExtractionMapImageClient::begin,
                imageChunk = ExtractionMapImageClient::chunk,
                imageEnd = ExtractionMapImageClient::end,
            )
            registerDogTagProperties()
            LOGGER.info("Fallback register FlagEntity renderer (client setup)")
            EntityRenderers.register(CtfContent.FLAG.get(), ::FlagEntityRenderer)
            val has = Minecraft.getInstance().entityRenderDispatcher.renderers.containsKey(CtfContent.FLAG.get())
            LOGGER.info("Renderer map contains flag_entity = $has")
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
