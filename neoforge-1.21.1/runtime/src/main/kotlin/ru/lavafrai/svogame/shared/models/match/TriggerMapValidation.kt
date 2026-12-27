package ru.lavafrai.svogame.shared.models.match

import ru.lavafrai.svogame.shared.models.AABB
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.TriggerMap
import kotlin.math.abs

/** Reject an inaccessible objective before moving anyone out of the lobby. */
fun validateTriggerMap(info: MapInfoResult.Success, roster: MatchRoster): TriggerMap {
    TriggerSides.validate(roster)
    val map = requireNotNull(info.trigger) { "У карты ${info.mapId} нет секции trigger" }
    require(map.centerX.isFinite() && map.centerZ.isFinite() &&
        abs(map.centerX) < 30_000_000 && abs(map.centerZ) < 30_000_000) { "Некорректный центр зоны" }
    require(map.areaSize in 1.0..60_000_000.0 && map.triggerSize >= 1.0 &&
        map.triggerSize < map.areaSize) { "Ожидается 1 ≤ triggerSize < areaSize" }
    require(map.speed.isFinite() && map.speed > 0 && map.pauseSeconds in 0..86400) {
        "Нужны положительная скорость trigger.speed и пауза от 0 до 86400 секунд"
    }
    require(map.travelSeconds in 0..86400) { "Время движения trigger.travelSeconds должно быть от 0 до 86400 секунд" }
    val left = map.centerX - map.areaSize / 2
    val right = map.centerX + map.areaSize / 2
    val top = map.centerZ - map.areaSize / 2
    val bottom = map.centerZ + map.areaSize / 2
    require(left >= -29_999_984 && right <= 29_999_984 && top >= -29_999_984 && bottom <= 29_999_984) {
        "Горячая зона выходит за пределы мира"
    }
    fun AABB.intersectsArea() = sameDimension(map.dimension) &&
        left < maxX + 1.0 && right >= minX && top < maxZ + 1.0 && bottom >= minZ
    fun AABB.coversArea() = sameDimension(map.dimension) &&
        left >= minX && right < maxX + 1.0 && top >= minZ && bottom < maxZ + 1.0

    require(info.bounds.coversArea()) { "Горячая зона выходит за границы карты" }
    require((info.forbiddenZones + info.safezones).none { it.intersectsArea() }) {
        "Горячая зона пересекает защищённую или запретную зону"
    }
    for (side in roster.sides) {
        val spawn = requireNotNull(map.spawns[side.id]) { "Нет спауна ${side.id}" }
        require(spawn.x in -29_999_984L until 29_999_984L && spawn.z in -29_999_984L until 29_999_984L &&
            info.bounds.sameDimension(spawn.dimension) &&
            info.violation(side.id, spawn.dimension, spawn.x + 0.5, spawn.y + 0.5, spawn.z + 0.5,
                ignoreY = false, preparing = true) == null) {
            "Спаун ${side.id} недоступен для этой стороны"
        }
        val zones = info.teamZones[side.id] ?: continue
        require(zones.forbiddenZones.none { it.intersectsArea() }) { "Горячая зона закрыта для ${side.id}" }
        if (zones.bounds.isNotEmpty()) {
            require(zones.bounds.any { it.coversArea() } || coveredByUnion(zones.bounds.filter { it.intersectsArea() },
                left, right, top, bottom)) { "Горячая зона выходит за границы ${side.id}" }
        }
    }
    return map
}

/** The active set of half-open rectangles only changes at their edges. Include the far boundary too. */
private fun coveredByUnion(boxes: List<AABB>, left: Double, right: Double, top: Double, bottom: Double): Boolean {
    val edges = boxes.flatMap { listOf(it.minX.toDouble(), it.maxX + 1.0) }.filter { it in left..right }
    val byZ = boxes.sortedBy { it.minZ }
    return (edges + left + right).distinct().all { x ->
        var end = top
        for (box in byZ) {
            if (box.minZ > end) break
            if (x >= box.minX && x < box.maxX + 1.0) end = maxOf(end, box.maxZ + 1.0)
        }
        end > bottom
    }
}
