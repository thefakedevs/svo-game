package ru.lavafrai.svogame.gameMod.svoex.indexed

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlocks

/** Lightweight reference to a clicked indexed block. No block entity or POI id required. */
data class SvoexIndexedBlockRef(
    val type: SvoexIndexedBlockType,
    val id: String,
    val dimension: String,
    val pos: BlockPos,
) {
    companion object {
        fun of(level: ServerLevel, pos: BlockPos, type: SvoexIndexedBlockType): SvoexIndexedBlockRef =
            SvoexIndexedBlockRef(
                type = type,
                id = IndexedBlocks.indexedId(type.id, IndexedBlocks.dimensionId(level), pos),
                dimension = IndexedBlocks.dimensionId(level),
                pos = pos.immutable(),
            )
    }
}
