package ru.lavafrai.svogame.gameMod.svoex.map

import java.util.UUID

data class EventMapBounds(
    val minX: Int,
    val minZ: Int,
    val maxX: Int,
    val maxZ: Int,
    val imageWidth: Int,
    val imageHeight: Int,
)

enum class ExtractionMarkerType(
    val displayName: String,
) {
    EVACUATION("Evacuation"),
    POINT_OF_INTEREST("Point of interest"),
    CONTAINER("Container"),
    SQUAD("Squad"),
    ENEMY_ACTIVITY("Enemy activity"),
    PLAYER_MARKER("My marker"),
}

data class ExtractionMapMarker(
    val id: UUID,
    val type: ExtractionMarkerType,
    val x: Double,
    val z: Double,
    val label: String,
)
