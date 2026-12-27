package ru.lavafrai.svogame.gameMod.common.map

import java.awt.Color
import java.awt.image.BufferedImage
import kotlin.math.abs

interface MapRenderStyle {
    val mode: MapRenderMode
    fun resolvePixel(sample: MapSurfaceSample, context: MapRenderContext): Int
    fun postProcess(image: BufferedImage, data: MapRenderData, context: MapRenderContext) {}
}

object MapRenderStyles {
    private val styles: Map<MapRenderMode, MapRenderStyle> = listOf(
        RawMapRenderStyle,
        TerrainMapRenderStyle,
        TacticalMapRenderStyle,
        UrbanMapRenderStyle,
        VanillaMapRenderStyle,
        RkkaMapRenderStyle,
        DebugClassMapRenderStyle,
        DebugRoofsMapRenderStyle,
        TopographicMapStyle(MapRenderMode.TOPO),
        TopographicMapStyle(MapRenderMode.WINTER),
    ).associateBy { it.mode }
    fun get(mode: MapRenderMode): MapRenderStyle = styles.getValue(mode)
}

object RawMapRenderStyle : MapRenderStyle {
    override val mode = MapRenderMode.RAW
    override fun resolvePixel(sample: MapSurfaceSample, context: MapRenderContext): Int = shade(sample.material.rawColor, sample.topY)
}

object TerrainMapRenderStyle : MapRenderStyle {
    override val mode = MapRenderMode.TERRAIN
    override fun resolvePixel(sample: MapSurfaceSample, context: MapRenderContext): Int = shade(classColor(sample.surfaceClass, terrain = true), sample.topY, 0.45)
}

object TacticalMapRenderStyle : MapRenderStyle {
    override val mode = MapRenderMode.TACTICAL
    override fun resolvePixel(sample: MapSurfaceSample, context: MapRenderContext): Int {
        val base = when (sample.surfaceClass) {
            SurfaceClass.WATER -> 0xFF295B78.toInt()
            SurfaceClass.VEGETATION -> 0xFF344832.toInt()
            SurfaceClass.ROAD -> 0xFFAAA396.toInt()
            SurfaceClass.BUILDING -> 0xFF787B7D.toInt()
            SurfaceClass.GROUND -> 0xFF6A5D44.toInt()
            SurfaceClass.RAIL -> 0xFFB08345.toInt()
            SurfaceClass.OTHER -> 0xFF55585A.toInt()
        }
        return shade(base, sample.topY, 0.55)
    }
    override fun postProcess(image: BufferedImage, data: MapRenderData, context: MapRenderContext) {
        drawRoofTint(image, data, 0xFF9FA7A9.toInt(), 0xFFB89B62.toInt(), 0.30)
        drawBuildingEdges(image, data, 0xFF252525.toInt(), roofOnly = true)
    }
}

object UrbanMapRenderStyle : MapRenderStyle {
    override val mode = MapRenderMode.URBAN
    override fun resolvePixel(sample: MapSurfaceSample, context: MapRenderContext): Int {
        val base = when (sample.surfaceClass) {
            SurfaceClass.WATER -> 0xFF234A63.toInt()
            SurfaceClass.VEGETATION -> 0xFF263225.toInt()
            SurfaceClass.ROAD -> 0xFFC1B9AA.toInt()
            SurfaceClass.BUILDING -> 0xFF8B8E92.toInt()
            SurfaceClass.GROUND -> 0xFF5A4E3B.toInt()
            SurfaceClass.RAIL -> 0xFFC18A34.toInt()
            SurfaceClass.OTHER -> 0xFF595959.toInt()
        }
        return shade(base, sample.topY, 0.65)
    }
    override fun postProcess(image: BufferedImage, data: MapRenderData, context: MapRenderContext) {
        drawRoofTint(image, data, 0xFFB8C1C4.toInt(), 0xFFD0A24F.toInt(), 0.46)
        drawBuildingEdges(image, data, 0xFF151515.toInt(), roofOnly = false)
    }
}

object VanillaMapRenderStyle : MapRenderStyle {
    override val mode = MapRenderMode.VANILLA
    override fun resolvePixel(sample: MapSurfaceSample, context: MapRenderContext): Int = sample.vanillaMapColor
}

object RkkaMapRenderStyle : MapRenderStyle {
    override val mode = MapRenderMode.RKKA
    override fun resolvePixel(sample: MapSurfaceSample, context: MapRenderContext): Int = rkkaGrade(sample.vanillaMapColor)
}

object DebugClassMapRenderStyle : MapRenderStyle {
    override val mode = MapRenderMode.DEBUG_CLASS
    override fun resolvePixel(sample: MapSurfaceSample, context: MapRenderContext): Int = when (sample.surfaceClass) {
        SurfaceClass.WATER -> 0xFF0055FF.toInt()
        SurfaceClass.VEGETATION -> 0xFF00AA00.toInt()
        SurfaceClass.ROAD -> 0xFFC0C0C0.toInt()
        SurfaceClass.BUILDING -> 0xFF333333.toInt()
        SurfaceClass.GROUND -> 0xFF8B5A2B.toInt()
        SurfaceClass.RAIL -> 0xFFFF9900.toInt()
        SurfaceClass.OTHER -> 0xFFFF00FF.toInt()
    }
}

object DebugRoofsMapRenderStyle : MapRenderStyle {
    override val mode = MapRenderMode.DEBUG_ROOFS
    override fun resolvePixel(sample: MapSurfaceSample, context: MapRenderContext): Int = darken(classColor(sample.surfaceClass, terrain = false), 0.45)
    override fun postProcess(image: BufferedImage, data: MapRenderData, context: MapRenderContext) {
        for (index in data.roofMask.indices) {
            val x = index % data.width
            val y = index / data.width
            when {
                data.flatRoofMask[index] -> image.setRGB(x, y, 0xFF00D7FF.toInt())
                data.pitchedRoofMask[index] -> image.setRGB(x, y, 0xFFFFC400.toInt())
            }
        }
        drawBuildingEdges(image, data, 0xFFFFFFFF.toInt(), roofOnly = true)
    }
}

private fun rkkaGrade(argb: Int): Int {
    val alpha = argb and -0x1000000
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    val hsb = Color.RGBtoHSB(r, g, b, null)
    val desaturated = Color.HSBtoRGB(hsb[0], (hsb[1] * 0.40f).coerceIn(0.0f, 1.0f), hsb[2])
    val cr = adjustContrastBrightness((desaturated shr 16) and 0xFF)
    val cg = adjustContrastBrightness((desaturated shr 8) and 0xFF)
    val cb = adjustContrastBrightness(desaturated and 0xFF)
    return alpha or (cr shl 16) or (cg shl 8) or cb
}

private fun adjustContrastBrightness(channel: Int): Int = (((channel - 128) * 1.10) + 128 + 25.5).toInt().coerceIn(0, 255)

private fun classColor(surfaceClass: SurfaceClass, terrain: Boolean): Int = when (surfaceClass) {
    SurfaceClass.WATER -> if (terrain) 0xFF2E75A3.toInt() else 0xFF295B78.toInt()
    SurfaceClass.VEGETATION -> if (terrain) 0xFF4E7041.toInt() else 0xFF375033.toInt()
    SurfaceClass.ROAD -> if (terrain) 0xFFA9A99D.toInt() else 0xFFA8A096.toInt()
    SurfaceClass.BUILDING -> if (terrain) 0xFF74777A.toInt() else 0xFF777777.toInt()
    SurfaceClass.GROUND -> if (terrain) 0xFF8A7651.toInt() else 0xFF68543A.toInt()
    SurfaceClass.RAIL -> 0xFFB47B34.toInt()
    SurfaceClass.OTHER -> 0xFF666666.toInt()
}

private fun shade(argb: Int, height: Int, amount: Double = 0.5): Int {
    val brightness = 0.78 + (Math.floorMod(height, 24).toDouble() / 24.0) * 0.16 * amount
    return multiply(argb, brightness)
}
private fun darken(argb: Int, amount: Double): Int = multiply(argb, amount)
private fun multiply(argb: Int, multiplier: Double): Int {
    val r = (((argb shr 16) and 0xFF) * multiplier).toInt().coerceIn(0, 255)
    val g = (((argb shr 8) and 0xFF) * multiplier).toInt().coerceIn(0, 255)
    val b = ((argb and 0xFF) * multiplier).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}
private fun blend(base: Int, overlay: Int, alpha: Double): Int {
    val inv = 1.0 - alpha
    val r = (((base shr 16) and 0xFF) * inv + ((overlay shr 16) and 0xFF) * alpha).toInt().coerceIn(0, 255)
    val g = (((base shr 8) and 0xFF) * inv + ((overlay shr 8) and 0xFF) * alpha).toInt().coerceIn(0, 255)
    val b = ((base and 0xFF) * inv + (overlay and 0xFF) * alpha).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}
private fun drawRoofTint(image: BufferedImage, data: MapRenderData, flat: Int, pitched: Int, alpha: Double) {
    for (index in data.roofMask.indices) {
        if (!data.roofMask[index]) continue
        val x = index % data.width
        val y = index / data.width
        val tint = if (data.pitchedRoofMask[index]) pitched else flat
        image.setRGB(x, y, blend(image.getRGB(x, y), tint, alpha))
    }
}
private fun drawBuildingEdges(image: BufferedImage, data: MapRenderData, color: Int, roofOnly: Boolean) {
    for (y in 1 until data.height - 1) for (x in 1 until data.width - 1) {
        val index = data.index(x, y)
        val center = if (roofOnly) data.roofMask[index] else data.materials[index].surfaceClass == SurfaceClass.BUILDING || data.roofMask[index]
        if (!center) continue
        fun edge(neighbor: Int) = if (roofOnly) !data.roofMask[neighbor] else
            data.materials[neighbor].surfaceClass != data.materials[index].surfaceClass || abs(data.heights[neighbor] - data.heights[index]) > 3
        if (edge(index - 1) || edge(index + 1) || edge(index - data.width) || edge(index + data.width)) {
            image.setRGB(x, y, color)
        }
    }
}
