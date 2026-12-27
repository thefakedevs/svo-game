package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.ChatFormatting
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.entity.player.Player
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.level.Level
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent
import net.neoforged.neoforge.registries.DeferredRegister
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import java.util.function.Supplier

object CommonMapContent {
    private val items = DeferredRegister.create(BuiltInRegistries.ITEM, SvoGameIds.MOD_ID)
    val MAP: Supplier<CommonMapItem> = items.register("map") { -> CommonMapItem(Item.Properties().stacksTo(1)) }

    fun register(modBus: IEventBus) {
        items.register(modBus)
        modBus.addListener<BuildCreativeModeTabContentsEvent> { event ->
            if (event.tabKey.location() == ResourceLocation.withDefaultNamespace("tools_and_utilities")) event.accept(MAP.get())
        }
    }
}

open class CommonMapItem(properties: Properties) : Item(properties) {
    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> {
        val stack = player.getItemInHand(hand)
        if (!level.isClientSide && (player !is ServerPlayer || !CommonMapServerState.open(player))) {
            return InteractionResultHolder.fail(stack)
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide)
    }

    override fun appendHoverText(stack: ItemStack, context: TooltipContext, tooltip: MutableList<Component>, flag: TooltipFlag) {
        tooltip += Component.translatable("item.svocraft.map.tooltip").withStyle(ChatFormatting.GRAY)
    }
}
