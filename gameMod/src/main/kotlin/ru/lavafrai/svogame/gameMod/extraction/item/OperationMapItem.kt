package ru.lavafrai.svogame.gameMod.extraction.item

import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.level.Level

class OperationMapItem(properties: Properties) : Item(properties) {
    override fun appendHoverText(
        stack: ItemStack,
        level: Level?,
        tooltip: MutableList<Component>,
        flag: TooltipFlag,
    ) {
        val tag = stack.tag ?: return
        val squadId = tag.getString("squadId").ifBlank { "unknown" }
        tooltip += Component.literal("Squad: $squadId").withStyle(ChatFormatting.GRAY)
        tag.getString("bounds").ifBlank { null }?.let { bounds ->
            tooltip += Component.literal("Bounds: $bounds").withStyle(ChatFormatting.DARK_GRAY)
        }

        val markers = tag.getString("markers")
            .split(";")
            .mapNotNull { row -> row.takeIf { it.isNotBlank() } }
        if (markers.isEmpty()) {
            tooltip += Component.literal("Known POI: none").withStyle(ChatFormatting.DARK_GRAY)
            return
        }

        tooltip += Component.literal("Known POI: ${markers.size}").withStyle(ChatFormatting.GRAY)
        markers.take(MAX_TOOLTIP_MARKERS).forEach { marker ->
            tooltip += Component.literal(marker.replace("|", " ")).withStyle(ChatFormatting.DARK_AQUA)
        }
        if (markers.size > MAX_TOOLTIP_MARKERS) {
            tooltip += Component.literal("+${markers.size - MAX_TOOLTIP_MARKERS} more").withStyle(ChatFormatting.DARK_GRAY)
        }
    }

    private companion object {
        const val MAX_TOOLTIP_MARKERS = 8
    }
}
