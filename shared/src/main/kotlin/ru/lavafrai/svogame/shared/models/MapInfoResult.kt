package ru.lavafrai.svogame.shared.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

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
        @SerialName("attackRespawnZone") val attackRespawnZone: AABB
    ) : MapInfoResult()

    @Serializable
    @SerialName("error")
    data class Error(
        @SerialName("error_message") val errorMessage: String,
        @SerialName("timestamp") val timestamp: Long = System.currentTimeMillis()
    ) : MapInfoResult()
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
    @SerialName("min_x") val minX: Long,
    @SerialName("min_y") val minZ: Long,
    @SerialName("min_z") val minY: Long,
    @SerialName("max_x") val maxX: Long,
    @SerialName("max_y") val maxY: Long,
    @SerialName("max_z") val maxZ: Long,
)

