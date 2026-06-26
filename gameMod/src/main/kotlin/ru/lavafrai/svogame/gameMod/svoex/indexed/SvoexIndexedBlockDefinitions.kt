package ru.lavafrai.svogame.gameMod.svoex.indexed

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.minecraft.server.MinecraftServer
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlocks
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionPoiSnapshot
import ru.lavafrai.svogame.gameMod.svoex.loot.LootContainerBlockEntity

object SvoexIndexedBlockDefinitions {
    fun snapshots(server: MinecraftServer): List<ExtractionPoiSnapshot> =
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
                ExtractionPoiSnapshot(
                    id = IndexedBlocks.indexedId(entry.type, entry.dimension, entry.pos),
                    type = entry.type,
                    preset = null,
                    settings = lootTableId?.let { JsonObject(mapOf("lootTableId" to JsonPrimitive(it))) } ?: JsonObject(emptyMap()),
                    dimension = entry.dimension,
                    x = entry.pos.x.toLong(),
                    y = entry.pos.y.toLong(),
                    z = entry.pos.z.toLong(),
                    facing = "north",
                )
            }
            .sortedWith(compareBy<ExtractionPoiSnapshot> { it.type }.thenBy { it.id })
}
