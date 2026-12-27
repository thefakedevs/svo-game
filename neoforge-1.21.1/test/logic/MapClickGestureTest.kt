package dev.svocraft.test

import ru.lavafrai.svogame.gameMod.common.client.map.MapClickGesture
import ru.lavafrai.svogame.gameMod.common.client.map.MapClickGesture.Action.*

fun main() {
    val gesture = MapClickGesture()
    fun click(ms: Long, x: Double = 200.0, y: Double = 100.0, op: Boolean = true) =
        gesture.click(x, y, ms, op)

    repeat(5) { check(click(it.toLong(), op = false) == REMOVE_MARKER) }
    check(!gesture.single(500))
    for (dt in listOf(0L, 1L, 125L, 275L)) {
        check(click(20) == NONE)
        check(!gesture.single(20 + dt))
        check(click(20 + dt, 204.0) == TELEPORT)
        check(!gesture.single(1000))
    }
    check(click(40) == NONE)
    check(click(316) == REMOVE_MARKER)
    check(gesture.single(592))
    check(!gesture.single(600))
    check(click(1000) == NONE)
    check(click(1100, 203.0, 103.0) == REMOVE_MARKER)
    check(click(1200, 203.0, 103.0) == TELEPORT)
    check(click(1300) == NONE)
    gesture.cancel()
    check(!gesture.single(1400, closing = true))
    check(click(1410) == NONE)
    check(gesture.single(1420, closing = true))
    check(!gesture.single(2000))
    check(click(2100) == NONE)
    check(click(2110, op = false) == REMOVE_MARKER)
    check(click(2120) == NONE)
    check(click(2000) == REMOVE_MARKER)
    println("PASS map click timing, distance, cancellation, single-click and permission change")
}
