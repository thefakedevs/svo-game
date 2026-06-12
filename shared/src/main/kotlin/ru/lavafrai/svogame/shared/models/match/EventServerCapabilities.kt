package ru.lavafrai.svogame.shared.models.match

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.MapId

@Serializable
data class GameModeDescriptor(
    val id: GameModeId,
    val displayName: String = id.value,
)

@Serializable
data class EventServerCapabilities(
    val runtimeEnabled: Boolean = true,
    val installedModes: List<GameModeDescriptor> = emptyList(),
    val availableMaps: List<MapId> = emptyList(),
    val activeMode: GameModeId? = null,
)
