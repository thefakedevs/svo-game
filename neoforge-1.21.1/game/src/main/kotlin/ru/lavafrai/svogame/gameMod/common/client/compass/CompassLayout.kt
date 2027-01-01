package ru.lavafrai.svogame.gameMod.common.client.compass

import ru.lavafrai.svogame.gameMod.common.map.network.CompassKind
import ru.lavafrai.svogame.gameMod.common.map.network.CompassPacket
import ru.lavafrai.svogame.gameMod.common.map.network.CompassPoint
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Bearings increase clockwise. North is -Z, east is +X. All offsets are in GUI pixels. */
internal object CompassLayout {
    const val HALF_WIDTH = 90
    const val EDGE = HALF_WIDTH - 3
    private const val STEP = 1.2

    fun heading(yaw: Double): Double = yaw + 180.0 - 360.0 * floor((yaw + 180.0) / 360.0)
    fun degrees(course: Double): Int = course.roundToInt() % 360

    fun offset(bearing: Double, course: Double): Int {
        val angle = bearing - course
        return ((angle - 360.0 * floor((angle + 180.0) / 360.0)) * STEP).roundToInt()
    }

    data class Icon(
        val kind: CompassKind, val offset: Int, val distance: Int, val alpha: Int,
        val primary: Boolean, val clipped: Boolean, var extra: Int = 0,
    ) {
        val showDistance get() = primary || abs(offset) <= 7
    }

    /** The server orders the objective, personal pin, nearest casualties and remaining exits. */
    fun project(points: List<CompassPoint>, x: Double, z: Double, course: Double, now: Long): List<Icon> {
        if (points.isEmpty()) return emptyList()
        val icons = ArrayList<Icon>(CompassPacket.VISIBLE)
        for ((index, point) in points.withIndex()) {
            val alpha = point.pin?.lifetime?.alpha(now) ?: 255
            if (alpha == 0) continue
            val squared = point.distanceSquared(x, z)
            if (squared < 0.25) continue // No usable bearing when directly on top of a target.
            if (point.kind == CompassKind.WOUNDED &&
                squared > CompassPacket.HELP_RADIUS * CompassPacket.HELP_RADIUS) continue
            val primary = index == 0 && (point.kind == CompassKind.FLAG || point.kind == CompassKind.EVACUATION)
            val bearing = Math.toDegrees(atan2(point.x - x, z - point.z))
            val raw = offset(bearing, course)
            val clipped = abs(raw) > EDGE
            if (clipped && !primary && point.kind != CompassKind.PERSONAL) continue
            val anchor = raw.coerceIn(-EDGE, EDGE)
            val near = icons.firstOrNull { abs(it.offset - anchor) < 14 }
            if (near != null) {
                near.extra++
            } else if (icons.size < CompassPacket.VISIBLE) {
                icons.add(Icon(point.kind, anchor, sqrt(squared).roundToInt(), alpha, primary, clipped))
            }
        }
        return icons
    }
}
