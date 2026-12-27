package ru.lavafrai.svogame.gameMod.svoex.item

import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.component.CustomData
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.world.item.Item
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.level.Level
import ru.lavafrai.svogame.gameMod.svoex.dogtag.SvoexDogTagReviveRegistry
import ru.lavafrai.svogame.gameMod.svoex.spectator.SvoexSpectatorBridge
import java.util.UUID

class DogTagItem(properties: Properties) : Item(properties) {
    override fun inventoryTick(stack: ItemStack, level: Level, entity: Entity, slot: Int, selected: Boolean) {
        super.inventoryTick(stack, level, entity, slot, selected)
        if (level.isClientSide) return
        val data = DogTagData.from(stack)
        if (!data.allowsRevive || data.ownerUuid == null) return
        val player = entity as? ServerPlayer ?: return
        SvoexDogTagReviveRegistry.data(level.server ?: return).remove(data.ownerUuid)
        SvoexSpectatorBridge.markDown(player, data.ownerUuid, data.teamId, data.ownerShowName)
        CustomData.update(DataComponents.CUSTOM_DATA, stack) { tag ->
            tag.putBoolean(DogTagData.ALLOWS_REVIVE, false)
            tag.putBoolean(DogTagData.IS_SQUAD_WIPE, SvoexSpectatorBridge.isSquadWiped(player, data.teamId))
        }
        SvoexSpectatorBridge.eliminateSquadIfWiped(player, data.teamId)
    }

    override fun appendHoverText(stack: ItemStack, context: Item.TooltipContext, tooltip: MutableList<Component>, flag: TooltipFlag) {
        val data = DogTagData.from(stack)
        tooltip += Component.literal(data.ownerShowName ?: "Unknown operator").withStyle(ChatFormatting.GRAY)
        data.teamId?.let { tooltip += Component.literal("Team: $it").withStyle(ChatFormatting.DARK_GRAY) }
        if (data.allowsRevive) {
            tooltip += Component.literal("Revive available").withStyle(ChatFormatting.GREEN)
        }
        if (data.isSquadWipe) {
            tooltip += Component.literal("Squad wipe").withStyle(ChatFormatting.RED)
        }
    }
}

data class DogTagData(
    val ownerUuid: UUID?,
    val ownerShowName: String?,
    val allowsRevive: Boolean,
    val teamId: String?,
    val isSquadWipe: Boolean,
) {
    companion object {
        const val OWNER_UUID = "ownerUuid"
        const val OWNER_SHOW_NAME = "ownerShowName"
        const val ALLOWS_REVIVE = "allowsRevive"
        const val TEAM_ID = "teamId"
        const val IS_SQUAD_WIPE = "isSquadWipe"

        fun from(stack: ItemStack): DogTagData {
            val tag = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()
            return DogTagData(
                ownerUuid = tag?.readOwnerUuid(),
                ownerShowName = tag?.getString(OWNER_SHOW_NAME)?.ifBlank { null },
                allowsRevive = tag?.getBoolean(ALLOWS_REVIVE) == true,
                teamId = tag?.getString(TEAM_ID)?.ifBlank { null },
                isSquadWipe = tag?.getBoolean(IS_SQUAD_WIPE) == true,
            )
        }

        private fun net.minecraft.nbt.CompoundTag.readOwnerUuid(): UUID? {
            if (hasUUID(OWNER_UUID)) return getUUID(OWNER_UUID)
            return getString(OWNER_UUID).ifBlank { null }?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        }
    }
}
