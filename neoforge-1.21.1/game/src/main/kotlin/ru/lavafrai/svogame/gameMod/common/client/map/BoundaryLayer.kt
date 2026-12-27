package ru.lavafrai.svogame.gameMod.common.client.map

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.renderer.RenderType
import ru.lavafrai.svogame.gameMod.common.map.network.MapFaction
import ru.lavafrai.svogame.gameMod.common.map.network.MapLimits
import kotlin.math.*

/** Only this layer changes when switching perspective. Pins, crew, objectives, the player's
 * membership and server-side enforcement are independent of this local setting. */
internal class BoundaryLayer {
    var visible = true
    var rules: MapLimits? = null
        private set
    var selection: MapFaction? = null
        private set
    val choices get() = rules?.takeIf { it.selectable }?.let { listOf(null) + it.sides.map { s -> s.faction } }.orEmpty()
    val selectable get() = visible && rules?.selectable == true
    private var shapes = emptyList<BoundaryContours.Shape>()
    private var layout: Layout? = null
    private val strokes = mutableListOf<Stroke>()
    private val lines = mutableListOf<Line>()

    fun update(next: MapLimits?) {
        val old = rules
        if (old == next) return
        rules = next
        if (next == null || !next.selectable || next.gameId != old?.gameId || old.selectable != next.selectable ||
            old.own != next.own || (selection != null && next.sides.none { it.faction == selection })) {
            selection = next?.own
        }
        rebuild()
    }

    fun select(next: MapFaction?) {
        if (!selectable || next !in choices || selection == next) return
        selection = next
        rebuild()
    }

    private fun rebuild() {
        shapes = rules?.let { BoundaryContours.build(it, selection) }.orEmpty()
        layout = null
        strokes.clear()
        lines.clear()
    }

    private data class Layout(val x: Double, val y: Double, val scale: Double, val width: Int, val top: Int, val bottom: Int)
    private data class Line(val x: Float, val y: Float, val u: Float, val v: Float, val color: Int)
    private data class Cut(val x: Float, val sign: Int, val color: Int)
    private data class Stroke(val x: Float, val y: Float, val length: Float, val color: Int)

    /** Intersect screen-space diagonals with the *merged* outline. Stop at the next crossing
     * so short or concave prohibited strips never paint onto legal terrain. Only rebuild on pan/zoom. */
    private fun project(view: MapViewport, shape: BoundaryContours.Shape) {
        val cuts = mutableMapOf<Int, MutableList<Cut>>()
        val margin = 18
        val x0 = -margin
        val x1 = view.width + margin
        val y0 = view.top - margin
        val y1 = view.bottom + margin
        fun x(n: Int) = view.x(n.toDouble()).roundToInt()
        fun y(n: Int) = view.y(n.toDouble()).roundToInt()
        for (edge in shape.edges) {
            val vertical = edge.vertical
            val at = if (vertical) x(edge.at) else y(edge.at)
            if (vertical && at !in x0..x1 || !vertical && at !in y0..y1) continue
            val start = if (vertical) max(y0, y(edge.from)) else max(x0, x(edge.from))
            val end = if (vertical) min(y1, y(edge.until)) else min(x1, x(edge.until))
            if (start >= end) continue
            val pos = at.toFloat()
            val line = if (vertical) Line(pos, start.toFloat(), pos + 1, end + 1f, edge.color)
                else Line(start.toFloat(), pos, end + 1f, pos + 1, edge.color)
            lines += line
            val sign = if (edge.positive == vertical) 1 else -1
            // Half-pixel origin prevents double intersections at vertices.
            val first = start + at + Math.floorMod(-start - at, 6)
            for (sum in first until end + at step 6) {
                val onX = if (vertical) pos else sum - pos + .5f
                cuts.getOrPut(sum) { mutableListOf() }.add(Cut(onX, sign, edge.color))
            }
        }
        for ((sum, row) in cuts) {
            row.sortBy { it.x }
            for ((i, cut) in row.withIndex()) {
                val other = row.getOrNull(i + cut.sign)
                val depth = if (other == null) 15f else min(15f, abs(other.x - cut.x) * if (other.sign == -cut.sign) .5f else 1f)
                if (depth > .5f) strokes += Stroke(cut.x, sum + .5f - cut.x, cut.sign * depth, cut.color)
            }
        }
    }

    fun draw(g: GuiGraphics, view: MapViewport) {
        if (!visible || shapes.isEmpty()) return
        val key = Layout(view.leftEdge, view.topEdge, view.scale, view.width, view.top, view.bottom)
        if (key != layout) {
            lines.clear()
            strokes.clear()
            for (shape in shapes) project(view, shape)
            layout = key
        }
        val pose = g.pose().last().pose()
        val buffer = g.bufferSource().getBuffer(RenderType.gui())
        fun vertex(x: Float, y: Float, color: Int) { buffer.addVertex(pose, x, y, 0f).setColor(color) }
        fun rect(line: Line, extra: Float, color: Int) {
            vertex(line.x - extra, line.y - extra, color)
            vertex(line.x - extra, line.v + extra, color)
            vertex(line.u + extra, line.v + extra, color)
            vertex(line.u + extra, line.y - extra, color)
        }
        for ((x, y, d, color) in strokes) {
            val a = MapSymbols.fade(color, 218)
            val b = color and 0xffffff
            val w = if (d > 0) .48f else -.48f
            vertex(x - w, y - w, a)
            vertex(x + w, y + w, a)
            vertex(x + d + w, y - d + w, b)
            vertex(x + d - w, y - d - w, b)
        }
        for (line in lines) rect(line, .55f, 0x97101a24.toInt())
        for (line in lines) rect(line, 0f, line.color)
        g.flush()
    }

    fun notes(): List<BoundaryContours.Note> = if (visible) shapes.flatMap { it.notes } else emptyList()
}
