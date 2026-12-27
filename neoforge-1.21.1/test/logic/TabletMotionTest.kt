package dev.svocraft.test

import ru.lavafrai.svogame.gameMod.common.client.map.TabletMotion
import kotlin.math.abs

fun main() {
    val flight = TabletMotion()
    fun near(x: Float, y: Float) = check(abs(x - y) < 0.00001f) { "$x != $y" }

    check(flight.position(1000L) == 0f)
    flight.turn(true, 1000L)
    check(flight.position(999L) == 0f)
    for (t in 0..400) {
        val p = flight.position(1000L + t)
        near(p, t / 400f)
        val pose = TabletMotion.Pose(p)
        check(pose.distance >= TabletMotion.EYE && pose.y <= 0f)
    }
    // A settled camera has no roll, bob, displacement or scale difference to the flat GUI.
    for (time in listOf(1400L, 3000L, 86400000L)) {
        val pose = TabletMotion.Pose(flight.position(time))
        check(pose.x == 0f && pose.y == 0f && pose.distance == TabletMotion.EYE)
        check(pose.pitch == 0f && pose.yaw == 0f && pose.roll == 0f)
    }
    flight.turn(false, 3100L)
    near(flight.position(3170L), 0.75f)
    flight.turn(true, 3170L)
    near(flight.position(3170L), 0.75f)
    near(flight.position(3270L), 1f)
    flight.turn(false, 3500L)
    check(flight.position(3780L) == 0f)
    flight.turn(true, 4000L)
    flight.turn(false, 4100L)
    near(flight.position(4100L), 0.25f)
    near(flight.position(4170L), 0f)
    near(TabletMotion.holster(0f), 0f)
    near(TabletMotion.holster(0.19f), 1f)
    flight.turn(true, 4400L)
    flight.stop()
    check(flight.position(4500L) == 0f)
    println("PASS tablet timing, reversible lift, projection lock and forced cancellation")
}
