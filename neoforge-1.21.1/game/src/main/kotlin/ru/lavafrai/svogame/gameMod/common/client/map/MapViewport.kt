package ru.lavafrai.svogame.gameMod.common.client.map

import ru.lavafrai.svogame.gameMod.common.map.EventMapBounds
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Use one scale for both world axes, even when one side of the PNG hit the 4096 px limit. */
internal class MapViewport {
    var bounds = EventMapBounds.fallback()
        private set
    var width = 1
        private set
    var top = 0
        private set
    var bottom = 1
        private set
    var zoom = 1.0
        private set
    private var fit = 1.0
    private var centerX = 0.0
    private var centerZ = 0.0
    private val middleX get() = width * 0.5
    private val middleY get() = (top + bottom) * 0.5
    private val maxZoom get() = max(16.0, min(256.0, 8.0 / fit))
    val scale get() = fit * zoom
    val leftEdge get() = x(bounds.minX.toDouble())
    val rightEdge get() = x(bounds.maxX.toDouble())
    val topEdge get() = y(bounds.minZ.toDouble())
    val bottomEdge get() = y(bounds.maxZ.toDouble())

    fun layout(width: Int, top: Int, bottom: Int, updated: EventMapBounds) {
        this.width = width.coerceAtLeast(1)
        this.top = top
        this.bottom = bottom.coerceAtLeast(top + 1)
        val changed = updated != bounds
        bounds = updated
        fit = min(
            max(1, width - 18) / (bounds.maxX.toDouble() - bounds.minX),
            max(1, bottom - top - 18) / (bounds.maxZ.toDouble() - bounds.minZ),
        )
        if (changed) reset() else {
            zoom = zoom.coerceAtMost(maxZoom)
            clamp()
        }
    }

    fun reset() {
        zoom = 1.0
        centerX = (bounds.minX.toDouble() + bounds.maxX) * 0.5
        centerZ = (bounds.minZ.toDouble() + bounds.maxZ) * 0.5
    }

    fun x(block: Double) = middleX + (block - centerX) * scale
    fun y(block: Double) = middleY + (block - centerZ) * scale
    fun worldX(pixel: Double) = centerX + (pixel - middleX) / scale
    fun worldZ(pixel: Double) = centerZ + (pixel - middleY) / scale

    fun inside(mx: Double, my: Double) =
        mx >= 0 && mx < width && my >= top && my < bottom &&
            mx >= leftEdge && mx < rightEdge && my >= topEdge && my < bottomEdge

    fun zoomBy(factor: Double, anchorX: Double = middleX, anchorY: Double = middleY) {
        val x = worldX(anchorX)
        val z = worldZ(anchorY)
        zoom = (zoom * factor).coerceIn(1.0, maxZoom)
        centerX += x - worldX(anchorX)
        centerZ += z - worldZ(anchorY)
        clamp()
    }

    fun pan(dx: Double, dy: Double) {
        centerX -= dx / scale
        centerZ -= dy / scale
        clamp()
    }

    private fun clamp() {
        centerX = constrain(centerX, bounds.minX, bounds.maxX, middleX / scale)
        centerZ = constrain(centerZ, bounds.minZ, bounds.maxZ, (bottom - top) / (2 * scale))
    }

    private fun constrain(value: Double, low: Int, high: Int, halfSpan: Double) =
        if (high - halfSpan <= low + halfSpan) (high.toDouble() + low) / 2
        else value.coerceIn(low + halfSpan, high - halfSpan)

    /** At least 48 GUI pixels between labels. Prefer 1, 2, 5 and powers of ten. */
    fun gridStep(minPixels: Double = 48.0): Int {
        val target = max(1.0, minPixels / scale)
        val unit = 10.0.pow(floor(log10(target)))
        return (unit * when (ceil(target / unit).toInt()) {
            1 -> 1
            2 -> 2
            in 3..5 -> 5
            else -> 10
        }).toInt()
    }
}
