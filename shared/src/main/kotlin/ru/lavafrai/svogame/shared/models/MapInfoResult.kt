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
        @SerialName("attackRespawnZone") val attackRespawnZone: AABB,
        @SerialName("bounds") val bounds: AABB? = null,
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
}

