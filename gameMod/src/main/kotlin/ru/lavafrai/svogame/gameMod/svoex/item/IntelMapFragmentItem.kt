package ru.lavafrai.svogame.gameMod.svoex.item

import net.minecraft.network.chat.Component
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack

class IntelMapFragmentItem(properties: Properties) : Item(properties) {
    override fun getName(stack: ItemStack): Component {
        val rule = stack.tag?.getString("svoexReveal")?.ifBlank { null } ?: "random"
        return Component.literal("SVOEX Intel [$rule]")
    }
}
