package dev.svocraft.test

import ru.lavafrai.svogame.gameMod.common.client.compass.CompassLayout
import ru.lavafrai.svogame.gameMod.common.map.MapPinLifetime
import ru.lavafrai.svogame.gameMod.common.map.network.CompassKind
import ru.lavafrai.svogame.gameMod.common.map.network.CompassPin
import ru.lavafrai.svogame.gameMod.common.map.network.CompassPoint
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

fun main() {
    val layout = CompassLayout
    fun point(degrees: Int, metres: Int = 40, kind: CompassKind = CompassKind.WOUNDED): CompassPoint {
        val angle = Math.toRadians(degrees.toDouble())
        val pin = if (kind == CompassKind.PERSONAL) CompassPin(UUID.randomUUID(), MapPinLifetime(90_000, 30_000)) else null
        return CompassPoint(kind, metres * sin(angle), -metres * cos(angle), pin)
    }
    fun markers(vararg points: CompassPoint, course: Double = 0.0, now: Long = 0L) =
        layout.project(points.toList(), 0.0, 0.0, course, now)
    for (degrees in -1080..1080) {
        val course = layout.heading(degrees - 180.0)
        check(layout.degrees(course) == Math.floorMod(degrees, 360))
        check(markers(point(degrees), course = course).single().offset == 0)
    }
    check(layout.degrees(359.7) == 0)
    check(layout.offset(1.0, 359.0) == 2 && layout.offset(359.0, 1.0) == -2)
    val goal = point(0, 120, CompassKind.FLAG)
    val pin = point(25, 82, CompassKind.PERSONAL)
    val exit = point(20, 200, CompassKind.EVACUATION)
    check(markers(goal).single().let { it.primary && it.showDistance && it.distance == 120 })
    check(markers(goal, course = 90.0).single().let { it.clipped && it.offset == -CompassLayout.EDGE })
    check(markers(exit, course = 270.0).single().let { it.clipped && it.offset == CompassLayout.EDGE })
    check(markers(goal, pin, point(-35)).map { it.showDistance } == listOf(true, false, false))
    check(markers(pin, course = 25.0).single().showDistance)
    check(markers(pin, now = 75_000).single().alpha == 128 && markers(pin, now = 90_000).isEmpty())
    check(markers(point(0, 50)).size == 1 && markers(point(0, 51)).isEmpty())
    check(markers(point(0, 0)).isEmpty() && markers(point(150)).isEmpty())
    check(markers(goal, point(1), point(-2)).single().let { it.kind == CompassKind.FLAG && it.extra == 2 })
    val crowd = listOf(goal, pin, point(30), point(31), point(-25), point(48), point(-55), point(67))
    for (i in 0..359) {
        val drawn = layout.project(crowd, 0.0, 0.0, i.toDouble(), 0)
        check(drawn.size in 1..4 && drawn.first().primary)
        check(drawn.sortedBy { it.offset }.zipWithNext().all { (left, right) -> right.offset - left.offset >= 14 })
    }
    println("PASS compass headings, north wrap, objective and exit, pin fade, help radius, clustering and cap")
}
