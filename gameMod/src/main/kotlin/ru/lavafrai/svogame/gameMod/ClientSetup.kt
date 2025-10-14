package ru.lavafrai.svogame.gameMod

import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.entity.EntityRenderers
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.client.event.EntityRenderersEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent
import org.slf4j.LoggerFactory
import ru.lavafrai.svogame.gameMod.mc.entity.model.FlagEntityModel
import ru.lavafrai.svogame.gameMod.mc.entity.renderer.FlagEntityRenderer

@Mod.EventBusSubscriber(modid = SvoGameMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = [Dist.CLIENT])
object ClientSetup {
    private val LOGGER = LoggerFactory.getLogger("svocraft/ClientSetup")

    @SubscribeEvent
    fun registerRenderers(event: EntityRenderersEvent.RegisterRenderers) {
        LOGGER.info("Registering FlagEntity renderer")

        event.registerEntityRenderer(
            SvoGameMod.Companion.Entities.FLAG.get(),
            ::FlagEntityRenderer
        )
    }

    @SubscribeEvent
    fun registerLayerDefinitions(event: EntityRenderersEvent.RegisterLayerDefinitions) {
        event.registerLayerDefinition(FlagEntityModel.LAYER_LOCATION, FlagEntityModel::createBodyLayer)
    }

    @SubscribeEvent
    fun onClientSetup(event: FMLClientSetupEvent) {
        event.enqueueWork {
            LOGGER.info("Fallback register FlagEntity renderer (client setup)")
            EntityRenderers.register(SvoGameMod.Companion.Entities.FLAG.get(), ::FlagEntityRenderer)
            val has = Minecraft.getInstance().entityRenderDispatcher.renderers.containsKey(SvoGameMod.Companion.Entities.FLAG.get())
            LOGGER.info("Renderer map contains flag_entity = $has")
        }
    }
}