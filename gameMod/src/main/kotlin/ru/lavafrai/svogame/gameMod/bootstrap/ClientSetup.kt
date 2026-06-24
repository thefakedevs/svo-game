package ru.lavafrai.svogame.gameMod.bootstrap

import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryNetwork
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.ctf.content.CtfContent
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.entity.EntityRenderers
import net.minecraft.world.item.ItemStack
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.client.event.RegisterColorHandlersEvent
import net.minecraftforge.client.event.EntityRenderersEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent
import org.slf4j.LoggerFactory
import ru.lavafrai.svogame.gameMod.ctf.client.CtfBoundaryHud
import ru.lavafrai.svogame.gameMod.ctf.entity.model.FlagEntityModel
import ru.lavafrai.svogame.gameMod.ctf.entity.renderer.FlagEntityRenderer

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
    }

    @SubscribeEvent
    fun registerLayerDefinitions(event: EntityRenderersEvent.RegisterLayerDefinitions) {
        event.registerLayerDefinition(FlagEntityModel.LAYER_LOCATION, FlagEntityModel::createBodyLayer)
    }

    @SubscribeEvent
    fun registerItemColors(event: RegisterColorHandlersEvent.Item) {
        event.register(
            { stack, tintIndex -> dogTagTint(stack, tintIndex) },
            SvoexContent.DOG_TAG.get(),
        )
    }

    @SubscribeEvent
    fun onClientSetup(event: FMLClientSetupEvent) {
        event.enqueueWork {
            CtfBoundaryNetwork.registerClientHandler(CtfBoundaryHud::update)
            LOGGER.info("Fallback register FlagEntity renderer (client setup)")
            EntityRenderers.register(CtfContent.FLAG.get(), ::FlagEntityRenderer)
            val has = Minecraft.getInstance().entityRenderDispatcher.renderers.containsKey(CtfContent.FLAG.get())
            LOGGER.info("Renderer map contains flag_entity = $has")
        }
    }

    private fun dogTagTint(stack: ItemStack, tintIndex: Int): Int {
        if (tintIndex != DOG_TAG_TINT_LAYER_INDEX) return 0xFFFFFF
        val tag = stack.tag ?: return DOG_TAG_DEFAULT_TINT
        if (tag.getString("svoexKind") == "unknown") return DOG_TAG_DEFAULT_TINT

        val ownerSquadId = tag.getString("svoexOwnerSquadId").ifBlank { null } ?: return DOG_TAG_DEFAULT_TINT
        val localSquadId = currentClientSquadId() ?: return DOG_TAG_DEFAULT_TINT
        return if (ownerSquadId == localSquadId) DOG_TAG_TEAMMATE_TINT else DOG_TAG_DEFAULT_TINT
    }

    private fun currentClientSquadId(): String? {
        val player = Minecraft.getInstance().player ?: return null
        val inventory = player.inventory
        for (slot in 0 until inventory.containerSize) {
            operationMapSquadId(inventory.getItem(slot))?.let { return it }
        }
        return null
    }

    private fun operationMapSquadId(stack: ItemStack): String? {
        val tag = stack.tag ?: return null
        if (tag.getString("svoexItem") != "operation_map") return null
        return tag.getString("squadId").ifBlank { null }
    }

    private const val DOG_TAG_TINT_LAYER_INDEX = 1
    private const val DOG_TAG_TEAMMATE_TINT = 0x35D06F
    private const val DOG_TAG_DEFAULT_TINT = 0x9A9A9A
}
