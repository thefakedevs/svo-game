@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package ru.lavafrai.svogame.shared.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

@Serializable
sealed class MapInfoResult {
    @Serializable
    @SerialName("success")
    data class Success(
        @SerialName("map_id") val mapId: String,
        @SerialName("archive_path") val archivePath: String,
        @SerialName("extract_path") val extractPath: String,
        @SerialName("attack_respawn") val attackRespawn: Coordinates,
        @SerialName("defense_respawn") val defenseRespawn: Coordinates,
        @SerialName("safezones") val safezones: List<AABB> = emptyList(),
        @SerialName("attackRespawnZone") val attackRespawnZone: AABB,
        @SerialName("bounds") val bounds: AABB,
        @SerialName("forbidden_zones") @JsonNames("forbiddenZones") val forbiddenZones: List<AABB> = emptyList(),
        @SerialName("team_zones") @JsonNames("teamZones") val teamZones: Map<String, TeamZones> = emptyMap(),
        val trigger: TriggerMap? = null,
    ) : MapInfoResult() {
        init {
            require(teamZones.keys.all { it.isNotBlank() && it == it.trim() }) { "Invalid team_zones ID" }
            require(teamZones.keys.map(::canonicalTeam).distinct().size == teamZones.size) {
                "Duplicate team_zones aliases for the same side"
            }
        }

        // Derived only, never persisted. Preserve exact custom IDs such as squad names.
        @kotlinx.serialization.Transient
        private val rules = teamZones.mapKeys { canonicalTeam(it.key) }

        fun zonesFor(teamId: String?): TeamZones? = teamId?.let { rules[canonicalTeam(it)] }

        fun violation(
            teamId: String?, dimension: String, x: Double, y: Double, z: Double, ignoreY: Boolean = false,
        ): BoundaryViolation? = violation(teamId, dimension, x, y, z, ignoreY, preparing = false)

        fun violation(
            teamId: String?, dimension: String, x: Double, y: Double, z: Double, ignoreY: Boolean, preparing: Boolean,
        ): BoundaryViolation? {
            if (!bounds.contains(dimension, x, y, z, ignoreY)) return BoundaryViolation.OUTSIDE
            val side = zonesFor(teamId)
            // The vehicle height exception never turns a forbidden volume into an infinite column.
            if (forbiddenZones.any { it.contains(dimension, x, y, z) } ||
                side?.forbiddenZones?.any { it.contains(dimension, x, y, z) } == true
            ) return BoundaryViolation.FORBIDDEN
            if (side != null && side.bounds.isNotEmpty() &&
                side.bounds.none { it.contains(dimension, x, y, z, ignoreY) }
            ) return BoundaryViolation.OUTSIDE
            if (preparing && side?.outsideBase(dimension, x, y, z, ignoreY) == true)
                return BoundaryViolation.PREPARATION
            return null
        }
    }

    @Serializable
    @SerialName("error")
    data class Error(
        @SerialName("error_message") val errorMessage: String,
        @SerialName("timestamp") val timestamp: Long = System.currentTimeMillis()
    ) : MapInfoResult()
}

@Serializable
data class TeamZones(
    val bounds: List<AABB> = emptyList(),
    @SerialName("forbidden_zones") @JsonNames("forbiddenZones") val forbiddenZones: List<AABB> = emptyList(),
    @SerialName("preparation_zones") @JsonNames("preparationZones") val preparationZones: List<AABB> = emptyList(),
) {
    /** Optional union. An absent zone leaves this side's usual rules unchanged. */
    fun outsideBase(dimension: String, x: Double, y: Double, z: Double, ignoreY: Boolean = false): Boolean =
        preparationZones.isNotEmpty() && preparationZones.none { it.contains(dimension, x, y, z, ignoreY) }
}

enum class BoundaryViolation { OUTSIDE, FORBIDDEN, PREPARATION }

private fun canonicalTeam(id: String): String = when (id) {
    "svo_attack", "attack" -> "attack"
    "svo_defence", "svo_defense", "defence", "defense" -> "defense"
    else -> id
}

@Serializable
data class Coordinates(
    @SerialName("dimension") val dimension: String,
    @SerialName("x") val x: Long,
    @SerialName("y") val y: Long,
    @SerialName("z") val z: Long,
)

@Serializable
data class AABB(
    @SerialName("dimension") val dimension: String,
    @SerialName("x1") val x1: Long,
    @SerialName("y1") val y1: Long,
    @SerialName("z1") val z1: Long,
    @SerialName("x2") val x2: Long,
    @SerialName("y2") val y2: Long,
    @SerialName("z2") val z2: Long,
) {
    // Вычисляемые свойства для получения минимальных и максимальных значений
    val minX: Long get() = minOf(x1, x2)
    val maxX: Long get() = maxOf(x1, x2)
    val minY: Long get() = minOf(y1, y2)
    val maxY: Long get() = maxOf(y1, y2)
    val minZ: Long get() = minOf(z1, z2)
    val maxZ: Long get() = maxOf(z1, z2)

    fun sameDimension(id: String): Boolean =
        dimension == id || dimension.removePrefix("minecraft:") == id.removePrefix("minecraft:")

    /** Both endpoint blocks belong to the box. The next block starts exactly at max + 1. */
    fun contains(dimension: String, x: Double, y: Double, z: Double, ignoreY: Boolean = false): Boolean =
        sameDimension(dimension) && x >= minX && x < maxX + 1.0 && z >= minZ && z < maxZ + 1.0 &&
            (ignoreY || (y >= minY && y < maxY + 1.0))

    fun containsBlock(dimension: String, x: Long, y: Long, z: Long): Boolean =
        sameDimension(dimension) && x in minX..maxX && y in minY..maxY && z in minZ..maxZ
}

