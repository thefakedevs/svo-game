package ru.lavafrai.svogame.gameMod.svoex.item

import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.MapItem
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.level.Level
import net.minecraftforge.client.extensions.common.IClientItemExtensions
import ru.lavafrai.svogame.gameMod.svoex.client.OperationMapItemClientExtensions
import java.util.function.Consumer

class OperationMapItem(properties: Properties) : Item(properties) {
    override fun initializeClient(consumer: Consumer<IClientItemExtensions>) {
        consumer.accept(OperationMapItemClientExtensions)
    }

    /**
     * Keeps vanilla map data alive for the custom item. The custom client renderer reads the same data,
     * so terrain generation and map packets remain on Minecraft's standard path.
     */
    override fun inventoryTick(stack: ItemStack, level: Level, entity: Entity, slotId: Int, isSelected: Boolean) {
        if (level.isClientSide) return
        val player = entity as? ServerPlayer ?: return
        if (stack.tag?.getString("svoexItem") != "operation_map") return

        val backingMap = ItemStack(Items.FILLED_MAP)
        backingMap.tag = stack.tag?.copy()
        Items.FILLED_MAP.inventoryTick(backingMap, level, player, slotId, isSelected)
        (Items.FILLED_MAP as MapItem).getUpdatePacket(backingMap, level, player)?.let(player.connection::send)
    }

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
