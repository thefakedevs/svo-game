package ru.lavafrai.svogame.gameMod.extraction.loot

import kotlinx.serialization.Serializable

@Serializable
data class ExtractionContainerPresetsFile(
    val presets: List<ExtractionContainerPreset> = emptyList(),
)

@Serializable
data class ExtractionContainerPreset(
    val id: String,
    val displayName: String = id,
    val lootTable: String,
)

@Serializable
data class ExtractionLootTableFile(
    val id: String,
    val rolls: Int = 3,
    val entries: List<ExtractionLootEntry> = emptyList(),
)

@Serializable
data class ExtractionLootEntry(
    val item: String,
    val weight: Int = 1,
    val minCount: Int = 1,
    val maxCount: Int = minCount,
)

data class ExtractionLootGenerationResult(
    val generatedNow: Boolean,
    val lootTableId: String?,
    val generatedStacks: Int,
)
