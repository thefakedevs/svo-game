package ru.lavafrai.svogame.gameMod.indexed

import net.minecraft.core.BlockPos
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraftforge.registries.ForgeRegistries

object IndexedBlocks {
    fun typeOf(block: Block): String? = (block as? IndexedBlockProvider)?.indexedBlockType

    fun recordPresent(level: Level, pos: BlockPos, block: Block): Boolean {
        val serverLevel = level as? ServerLevel ?: return false
        val type = typeOf(block) ?: return false
        val entry = IndexedBlockEntry(
            type = type,
            dimension = dimensionId(serverLevel),
            pos = pos.immutable(),
            blockId = blockId(block),
        )
        data(serverLevel).upsert(entry)
        return true
    }

    fun recordRemoved(level: Level, pos: BlockPos, block: Block): Boolean {
        val serverLevel = level as? ServerLevel ?: return false
        typeOf(block) ?: return false
        data(serverLevel).remove(dimensionId(serverLevel), pos)
        return true
    }

    fun entries(server: MinecraftServer): List<IndexedBlockEntry> =
        server.allLevels.flatMap { level -> data(level).all() }
            .distinctBy { it.key }
            .sortedWith(
                compareBy<IndexedBlockEntry> { it.dimension }
                    .thenBy { it.type }
                    .thenBy { it.pos.x }
                    .thenBy { it.pos.y }
                    .thenBy { it.pos.z }
            )

    fun data(level: ServerLevel): IndexedBlocksData =
        level.dataStorage.computeIfAbsent(
            IndexedBlocksData::load,
            ::IndexedBlocksData,
            IndexedBlocksData.DATA_NAME,
        )

    fun dimensionId(level: ServerLevel): String = level.dimension().location().toString()

    fun blockId(block: Block): String =
        ForgeRegistries.BLOCKS.getKey(block)?.toString() ?: block.descriptionId

    fun indexedId(type: String, dimension: String, pos: BlockPos): String {
        val dimensionPart = dimension.substringAfter(':').sanitizeIdPart()
        return type + "_" + dimensionPart + "_" + pos.x + "_" + pos.y + "_" + pos.z
    }

    private fun String.sanitizeIdPart(): String =
        map { char -> if (char.isLetterOrDigit() || char == '_' || char == '-') char else '_' }
            .joinToString("")
            .ifBlank { "world" }
}
