package ru.lavafrai.svogame.shared.models.duel

import kotlinx.serialization.Serializable

/**
 * Канон геометрии ямки с прокси; лобби-мод применяет для AABB.
 * [dimension] — ключ измерения Minecraft, напр. "minecraft:overworld".
 *
 * **Координаты min/max** — включительные **индексы блоков** (как у F3 при наведении на угол области):
 * объём — объединение блоков от min до max по каждой оси; совпадает с [containsPlayerFeet].
 * min/max можно задавать в любом порядке — перед проверкой вызывайте [normalized].
 */
@Serializable
data class DuelPitRegionConfig(
    val dimension: String = "minecraft:overworld",
    val minX: Double = 0.0,
    val minY: Double = 0.0,
    val minZ: Double = 0.0,
    val maxX: Double = 0.0,
    val maxY: Double = 0.0,
    val maxZ: Double = 0.0,
) {
    /** Приводит min* / max* к виду min ≤ max по каждой оси (частая ошибка в конфиге — перепутан Z). */
    fun normalized(): DuelPitRegionConfig = copy(
        minX = minOf(minX, maxX),
        maxX = maxOf(minX, maxX),
        minY = minOf(minY, maxY),
        maxY = maxOf(minY, maxY),
        minZ = minOf(minZ, maxZ),
        maxZ = maxOf(minZ, maxZ),
    )

    /**
     * Ноги игрока внутри выделения из блоков: по каждой оси полуинтервал [min, max+1),
     * как у сущности в мире (блок N занимает [N, N+1)).
     */
    fun containsPlayerFeet(x: Double, y: Double, z: Double): Boolean {
        val n = normalized()
        return x >= n.minX && x < n.maxX + 1.0 &&
            y >= n.minY && y < n.maxY + 1.0 &&
            z >= n.minZ && z < n.maxZ + 1.0
    }
}
