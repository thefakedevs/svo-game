package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.resources.ResourceKey
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import java.util.UUID

internal data class SvoexChannel(
    val id: String,
    val action: SvoexChannelAction,
    val indexedBlockId: String,
    val deathId: String,
    val actorUuid: UUID,
    val actorSquadId: String,
    val ownerUuid: UUID?,
    val startedAtEpochMillis: Long,
    val endsAtEpochMillis: Long,
    val radius: Double,
    val levelKey: ResourceKey<Level>,
    val x: Double,
    val y: Double,
    val z: Double,
    val insertedTag: ItemStack,
)

internal sealed interface SvoexChannelCompletion {
    data object Completed : SvoexChannelCompletion
    data class Cancel(val reason: String) : SvoexChannelCompletion
}
