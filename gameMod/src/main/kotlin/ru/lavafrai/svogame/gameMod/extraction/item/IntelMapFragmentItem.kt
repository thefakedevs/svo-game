package ru.lavafrai.svogame.gameMod.extraction.item

import net.minecraft.network.chat.Component
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResultHolder
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import ru.lavafrai.svogame.gameMod.server.GameController

class IntelMapFragmentItem(properties: Properties) : Item(properties) {
    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResultHolder<ItemStack> {
        val stack = player.getItemInHand(hand)
        if (level.isClientSide) return InteractionResultHolder.success(stack)
        val serverPlayer = player as? net.minecraft.server.level.ServerPlayer
            ?: return InteractionResultHolder.pass(stack)
        val used = GameController.getInstance()?.useExtractionIntel(serverPlayer, stack) ?: false
        if (used && !player.abilities.instabuild) {
            stack.shrink(1)
        }
        return if (used) InteractionResultHolder.consume(stack) else InteractionResultHolder.fail(stack)
    }

    override fun getName(stack: ItemStack): Component {
        val rule = stack.tag?.getString("svoexReveal")?.ifBlank { null } ?: "random"
        return Component.literal("SVOEX Intel [$rule]")
    }
}
