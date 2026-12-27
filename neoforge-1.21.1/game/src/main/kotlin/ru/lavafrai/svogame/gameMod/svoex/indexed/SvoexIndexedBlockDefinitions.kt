package ru.lavafrai.svogame.gameMod.svoex.indexed

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.minecraft.core.BlockPos
import net.minecraft.server.MinecraftServer
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlocks
import ru.lavafrai.svogame.gameMod.svoex.loot.LootContainerBlockEntity

/** Snapshot view of SVOEX indexed blocks, independent from Extraction map/runtime models. */
object SvoexIndexedBlockDefinitions {
    data class Snapshot(
        val id: String,
        val type: String,
        val settings: JsonObject,
        val dimension: String,
        val pos: BlockPos,
    )

    fun snapshots(server: MinecraftServer): List<Snapshot> =
        IndexedBlocks.entries(server)
            .map { entry ->
                val lootTableId = if (entry.type == SvoexIndexedBlockType.LOOT_CONTAINER.id) {
                    server.allLevels
                        .firstOrNull { IndexedBlocks.dimensionId(it) == entry.dimension }
                        ?.getBlockEntity(entry.pos)
                        ?.let { it as? LootContainerBlockEntity }
                        ?.lootTableId
                        ?: LootContainerBlockEntity.DEFAULT_LOOT_TABLE_ID
                } else {
                    null
                }
                Snapshot(
                    id = IndexedBlocks.indexedId(entry.type, entry.dimension, entry.pos),
                    type = entry.type,
                    settings = lootTableId?.let { JsonObject(mapOf("lootTableId" to JsonPrimitive(it))) } ?: JsonObject(emptyMap()),
                    dimension = entry.dimension,
                    pos = entry.pos.immutable(),
                )
            }
            .sortedWith(compareBy<Snapshot> { it.type }.thenBy { it.id })
}
