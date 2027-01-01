package ru.lavafrai.svogame.gameMod.common.map

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity
import net.minecraft.world.entity.player.Player
import java.util.UUID

data class EventMapBounds(
    val minX: Int,
    val minZ: Int,
    val maxX: Int,
    val maxZ: Int,
    val imageWidth: Int,
    val imageHeight: Int,
) {
    // North-west is inclusive. maxX/maxZ are the outer edges of the last block.
    fun valid(): Boolean = minX >= -WORLD_LIMIT && minZ >= -WORLD_LIMIT &&
        maxX <= WORLD_LIMIT && maxZ <= WORLD_LIMIT && minX < maxX && minZ < maxZ &&
        imageWidth in 1..MAX_SIZE && imageHeight in 1..MAX_SIZE

    companion object {
        const val MAX_SIZE = 4096
        const val WORLD_LIMIT = 30_000_000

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
    TEAMMATE("Teammate"),
    VEHICLE("Vehicle"),
    BASE("Base"),
    WOUNDED("Wounded ally"),
}

enum class MapUnitSide { FRIENDLY, BLUE, RED, GREEN, OTHER }

/** Seats can be intermediate mounts. Only an occupied SBW/MCSP vehicle is a unit. */
internal fun Player.mapVehicle(): VehicleEntity? {
    var mount = vehicle
    var outer: VehicleEntity? = null
    while (mount != null) {
        if (mount is VehicleEntity && mount.isAlive) outer = mount
        mount = mount.vehicle
    }
    return outer
}

data class CommonMapMarker(
    val id: UUID,
    val type: CommonMapMarkerType,
    val x: Double,
    val z: Double,
    val label: String,
    val active: Boolean = true,
    val ownerUuid: UUID? = null,
    val lifetime: MapPinLifetime? = null,
    val side: MapUnitSide = MapUnitSide.FRIENDLY,
    val crew: List<String> = emptyList(),
)

/** Each endpoint uses its own monotonic clock. Only remaining durations cross the network. */
data class MapPinLifetime(val expiresAtMillis: Long, val fadeMillis: Long) {
    init {
        require(fadeMillis > 0)
    }

    fun alpha(now: Long): Int {
        val remaining = expiresAtMillis - now
        return when {
            remaining <= 0 -> 0
            remaining >= fadeMillis -> 255
            else -> ((remaining * 255 + fadeMillis - 1) / fadeMillis).toInt()
        }
    }
}

data class CommonMapPoint(
    val id: UUID,
    val type: CommonMapMarkerType,
    val name: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val active: Boolean,
)
