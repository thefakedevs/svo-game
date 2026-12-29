package ru.lavafrai.svogame.shared.models.match

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.MapId

@Serializable
data class GameModeDescriptor(
    val id: GameModeId,
    val displayName: String = id.value,
    val rules: List<RuleDescriptor> = emptyList(),
    val teams: List<TeamDescriptor> = emptyList(),
    val actions: List<String> = emptyList(),
    val lateJoin: Boolean = false,
)

@Serializable
data class EventServerCapabilities(
    val runtimeEnabled: Boolean = true,
    val installedModes: List<GameModeDescriptor> = emptyList(),
    val availableMaps: List<MapId> = emptyList(),
    val activeMode: GameModeId? = null,
    val maps: List<MapCapability> = emptyList(),
    val preparedMatchId: String? = null,
    val backups: List<String> = emptyList(),
)
