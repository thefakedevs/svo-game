package ru.lavafrai.svogame.gameMod.common.client.map

import ru.lavafrai.svogame.gameMod.common.map.network.MapFaction
import ru.lavafrai.svogame.gameMod.common.map.network.MapLimits
import ru.lavafrai.svogame.gameMod.common.map.network.MapRect
import ru.lavafrai.svogame.gameMod.common.map.network.SideLimits

/** Split only at actual block edges. A cell is either allowed, or has a bit for each
 * excluded faction. Coalescing adjacent equal edges removes seams between boxes. */
internal object BoundaryContours {
    data class Edge(
        val vertical: Boolean, val at: Int, val from: Int, val until: Int,
        val positive: Boolean, val color: Int,
    )
    data class Note(
        val anchor: MapRect, val extent: MapRect,
        val base: MapFaction?, val excluded: List<MapFaction>, val color: Int,
    )
    data class Shape(val edges: List<Edge>, val notes: List<Note>)

    const val RED = 0xffef533e.toInt()
    const val AMBER = 0xfff9a328.toInt()

    fun color(side: MapFaction) = when (side) {
        MapFaction.BLUE, MapFaction.DEFENSE -> 0xff4085ff.toInt()
        MapFaction.RED, MapFaction.ATTACK -> 0xfffa514a.toInt()
        MapFaction.GREEN -> 0xff4cc67b.toInt()
    }

    fun build(rules: MapLimits, selection: MapFaction?): List<Shape> {
        val overview = rules.selectable && selection == null
        val sides = if (overview) rules.sides else rules.sides.filter {
            it.faction == (if (rules.selectable) selection else rules.own)
        }
        val showBases = overview && rules.preparing
        val boxes = buildList {
            add(rules.area)
            addAll(rules.denied)
            for (s in sides) {
                addAll(s.bounds.orEmpty())
                addAll(s.denied)
                addAll(s.bases.orEmpty())
            }
        }
        val xs = boxes.flatMap { listOf(it.left, it.right) }.filter { it in rules.area.left..rules.area.right }
            .distinct().sorted()
        val zs = boxes.flatMap { listOf(it.top, it.bottom) }.filter { it in rules.area.top..rules.area.bottom }
            .distinct().sorted()
        val all = (1 shl sides.size.coerceAtLeast(1)) - 1
        val common = Grid(xs, zs, all)
        val baseGrids = sides.map { if (showBases && it.bases != null) Grid(xs, zs, all) else null }
        fun SideLimits.allowed(x: Int, z: Int) = bounds?.any { it.contains(x, z) } != false &&
            denied.none { it.contains(x, z) } && bases?.any { it.contains(x, z) } != false
        for (row in 0 until zs.lastIndex) for (col in 0 until xs.lastIndex) {
            val x = xs[col]
            val z = zs[row]
            val blocked = rules.denied.any { it.contains(x, z) }
            var mask = if (blocked) all else 0
            for ((i, side) in sides.withIndex()) {
                val denied = blocked || !side.allowed(x, z)
                val grid = baseGrids[i]
                if (grid != null) grid[col, row] = if (denied) all else 0
                else if (denied) mask = mask or (1 shl i)
            }
            common[col, row] = mask
        }
        return buildList {
            add(common.shape(if (overview) sides else emptyList(), null))
            for ((i, grid) in baseGrids.withIndex()) if (grid != null) add(grid.shape(emptyList(), sides[i].faction))
        }
    }

    private class Grid(val xs: List<Int>, val zs: List<Int>, val all: Int) {
        private val width = xs.lastIndex
        private val height = zs.lastIndex
        private val data = IntArray(width * height)
        operator fun set(x: Int, z: Int, mask: Int) { data[z * width + x] = mask }
        private operator fun get(x: Int, z: Int) =
            if (x in 0 until width && z in 0 until height) data[z * width + x] else all

        fun shape(sides: List<SideLimits>, base: MapFaction?): Shape {
            fun tint(mask: Int) = if (base != null) color(base) else if (mask == all) RED else AMBER
            val edges = mutableListOf<Edge>()
            // Emit a stroke on the more restricted side. Where two disjoint bans meet
            // both directions are relevant, even though their actual border is shared.
            fun sweep(vertical: Boolean, across: List<Int>, along: List<Int>, positive: Boolean) {
                for (i in across.indices) {
                    var start = 0
                    var previous = 0
                    for (j in along.indices) {
                        val before = if (vertical) get(i - 1, j) else get(j, i - 1)
                        val after = if (vertical) get(i, j) else get(j, i)
                        val into = if (positive) after else before
                        val from = if (positive) before else after
                        val mask = if (j < along.lastIndex && (into and from.inv()) != 0) into else 0
                        if (mask == previous) continue
                        if (previous != 0) edges.add(Edge(vertical, across[i], along[start], along[j], positive, tint(previous)))
                        previous = mask
                        start = j
                    }
                }
            }
            for (positive in listOf(false, true)) {
                sweep(true, xs, zs, positive)
                sweep(false, zs, xs, positive)
            }
            val notes = mutableListOf<Note>()
            if (base != null || sides.isNotEmpty()) {
                components(base != null) { mask, anchor, extent ->
                    val excluded = if (mask == all) emptyList() else
                        sides.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.map { it.faction }
                    notes += Note(anchor, extent, base, excluded, tint(mask))
                }
            }
            return Shape(edges, notes)
        }

        /** One label per connected region, anchored inside it, including L-shaped regions. */
        private fun components(base: Boolean, emit: (Int, MapRect, MapRect) -> Unit) {
            val seen = BooleanArray(data.size)
            val queue = ArrayDeque<Int>()
            for (first in data.indices) {
                val mask = data[first]
                if (seen[first] || (mask == 0) != base) continue
                var best: MapRect? = null
                var area = 0L
                var left = first % width
                var right = left
                var top = first / width
                var bottom = top
                fun accept(i: Int) {
                    if (!seen[i] && data[i] == mask) {
                        seen[i] = true
                        queue.addLast(i)
                    }
                }
                accept(first)
                while (queue.isNotEmpty()) {
                    val cell = queue.removeFirst()
                    val col = cell % width
                    val row = cell / width
                    left = minOf(left, col)
                    right = maxOf(right, col)
                    top = minOf(top, row)
                    bottom = maxOf(bottom, row)
                    val size = (xs[col + 1] - xs[col]).toLong() * (zs[row + 1] - zs[row])
                    if (size > area) {
                        best = MapRect(xs[col], zs[row], xs[col + 1], zs[row + 1])
                        area = size
                    }
                    if (col > 0) accept(cell - 1)
                    if (col + 1 < width) accept(cell + 1)
                    if (row > 0) accept(cell - width)
                    if (row + 1 < height) accept(cell + width)
                }
                emit(mask, checkNotNull(best), MapRect(xs[left], zs[top], xs[right + 1], zs[bottom + 1]))
            }
        }
    }
}
