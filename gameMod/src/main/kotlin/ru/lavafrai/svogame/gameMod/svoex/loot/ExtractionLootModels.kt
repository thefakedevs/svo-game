package ru.lavafrai.svogame.gameMod.svoex.loot

import kotlinx.serialization.Serializable

@Serializable
data class ExtractionLootTableFile(
    val id: String,
    val rolls: Int = 0,
    val entries: List<ExtractionLootEntry> = emptyList(),
)

@Serializable
data class ExtractionLootEntry(
    val item: String,
    val weight: Int = 1,
    val minCount: Int = 1,
    val maxCount: Int = 1,
)

data class ExtractionLootGenerationResult(
    val generatedNow: Boolean,
    val lootTableId: String?,
    val generatedStacks: Int,
)
