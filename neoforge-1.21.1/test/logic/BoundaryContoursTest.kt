package dev.svocraft.test

import ru.lavafrai.svogame.gameMod.common.client.map.BoundaryContours as Outline
import ru.lavafrai.svogame.gameMod.common.map.network.MapFaction
import ru.lavafrai.svogame.gameMod.common.map.network.MapLimits
import ru.lavafrai.svogame.gameMod.common.map.network.MapRect
import ru.lavafrai.svogame.gameMod.common.map.network.SideLimits
import ru.lavafrai.svogame.shared.models.*
import java.util.UUID
import kotlin.random.Random

/** Check every unit edge against the actual authority, including sign, not just line count. */
fun main() {
    val rng = Random(723)
    val dim = "minecraft:overworld"
    val spawn = Coordinates(dim, 0, 0, 0)
    val world = MapRect(-11, -11, 12, 12)
    fun MapRect.box() = AABB("overworld", (right - 1).toLong(), 80, top.toLong(),
        left.toLong(), -64, (bottom - 1).toLong())
    fun rectangles() = List(rng.nextInt(5)) {
        val x = rng.nextInt(-15, 15)
        val z = rng.nextInt(-15, 15)
        MapRect(x, z, x + rng.nextInt(1, 21), z + rng.nextInt(1, 21))
    }
    val id = UUID.randomUUID()
    val blue = MapFaction.BLUE
    var checks = 0
    repeat(220) { step ->
        val global = rectangles()
        val forbidden = rectangles()
        val bounds = rectangles().takeIf { it.isNotEmpty() }
        val bases = rectangles().takeIf { it.isNotEmpty() && step % 2 == 0 }
        val side = SideLimits(blue, bounds, forbidden, bases)
        val slice = MapLimits(id, world, global, listOf(side), blue, false, step % 2 == 0)
        val rules = MapInfoResult.Success("test", "", "", spawn, spawn, attackRespawnZone = world.box(),
            bounds = world.box(), forbiddenZones = global.map { it.box() },
            teamZones = mapOf("blue" to TeamZones(bounds.orEmpty().map { it.box() },
                forbidden.map { it.box() }, bases.orEmpty().map { it.box() })))
        val edges = Outline.build(slice, null).single().edges
        check(edges == Outline.build(slice.copy(selectable = true), blue).single().edges)
        fun denied(x: Int, z: Int) = rules.violation("blue", dim, x + .5, 0.0, z + .5, false, slice.preparing) != null
        for (vertical in listOf(false, true)) for (i in -11..12) for (j in -11..11) {
            val a = if (vertical) denied(i - 1, j) else denied(j, i - 1)
            val b = if (vertical) denied(i, j) else denied(j, i)
            val segments = edges.filter { it.vertical == vertical && it.at == i && j in it.from until it.until }
            if (a == b) check(segments.isEmpty()) { "Internal seam $segments" }
            else check(segments.single().positive == b && segments.single().color == Outline.RED)
            checks++
        }
    }
    val left = MapRect(-10, -5, -5, 6)
    val right = MapRect(5, -5, 10, 6)
    val top = MapRect(-3, -10, 4, -6)
    val red = MapFaction.RED
    val green = MapFaction.GREEN
    val sides = listOf(SideLimits(blue, null, listOf(right), listOf(left)),
        SideLimits(red, null, listOf(left), listOf(right)), SideLimits(green, null, listOf(left, right), null))
    val admin = MapLimits(id, world, listOf(top), sides, null, true, true)
    val prep = Outline.build(admin, null)
    check(prep.flatMap { it.notes }.mapNotNull { it.base }.toSet() == setOf(blue, red))
    val battle = admin.copy(preparing = false, sides = sides.map { it.copy(bases = null) })
    val notes = Outline.build(battle, null).single().notes
    check(notes.size == 3 && notes.single { it.excluded.isEmpty() }.color == Outline.RED)
    check(notes.any { it.color == Outline.AMBER && it.excluded == listOf(red, green) && it.anchor == left })
    check(notes.any { it.color == Outline.AMBER && it.excluded == listOf(blue, green) && it.anchor == right })
    check(runCatching { admin.copy(selectable = false, own = red) }.isFailure)
    check(runCatching { admin.copy(sides = sides + sides.first()) }.isFailure)
    println("PASS $checks authority/contour comparisons, merged overlaps, base and ban labels, restricted views")
}
