package ru.lavafrai.svogame.gameMod.common.map

import java.util.UUID

data class EventMapBounds(
    val minX: Int,
    val minZ: Int,
    val maxX: Int,
    val maxZ: Int,
    val imageWidth: Int,
    val imageHeight: Int,
) {
    companion object {
        fun fallback(): EventMapBounds = EventMapBounds(
            minX = -1000,
            minZ = -1000,
            maxX = 1000,
            maxZ = 1000,
            imageWidth = 2048,
            imageHeight = 2048,
        )
    }
}

enum class CommonMapMarkerType(
    val displayName: String,
) {
    EVACUATION("Evacuation"),
    POINT_OF_INTEREST("Point of interest"),
    CONTAINER("Container"),
    SQUAD("Squad"),
    ENEMY_ACTIVITY("Enemy activity"),
    PLAYER_MARKER("My marker"),
}

data class CommonMapMarker(
    val id: UUID,
    val type: CommonMapMarkerType,
    val x: Double,
    val z: Double,
    val label: String,
    val active: Boolean = true,
    val ownerUuid: UUID? = null,
)

data class CommonMapPoint(
    val id: UUID,
    val name: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val active: Boolean,
)
