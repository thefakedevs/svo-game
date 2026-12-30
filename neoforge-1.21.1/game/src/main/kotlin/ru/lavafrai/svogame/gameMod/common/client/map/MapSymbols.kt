package ru.lavafrai.svogame.gameMod.common.client.map

import com.mojang.math.Axis
import net.minecraft.client.gui.GuiGraphics
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerType
import ru.lavafrai.svogame.gameMod.common.map.MapUnitSide
import kotlin.math.min

/** The map and its layer controls share the same pixel symbols. */
internal object MapSymbols {
    val ink = 0xff08121b.toInt()
    val light = 0xfff0f7fc.toInt()
    val muted = 0xffa4bdcb.toInt()
    val accent = 0xff80d2ff.toInt()
    val blue = 0xff429aff.toInt()
    val yellow = 0xffffe143.toInt()

    fun fade(argb: Int, alpha: Int): Int =
        (argb and 0xffffff) or ((((argb ushr 24) * alpha + 127) / 255) shl 24)

    private fun unitColor(side: MapUnitSide) = when (side) {
        MapUnitSide.RED -> 0xffc33930.toInt()
        MapUnitSide.GREEN -> 0xff258552.toInt()
        MapUnitSide.BLUE, MapUnitSide.FRIENDLY -> 0xff1d67df.toInt()
        MapUnitSide.OTHER -> 0xff5d6e80.toInt()
    }

    fun labelColor(side: MapUnitSide) = when (side) {
        MapUnitSide.RED -> 0xffff7868.toInt()
        MapUnitSide.GREEN -> 0xff8cdb78.toInt()
        MapUnitSide.BLUE -> 0xff63bdff.toInt()
        else -> light
    }

    fun pinColor(side: MapUnitSide, own: Boolean) = when {
        side != MapUnitSide.FRIENDLY -> labelColor(side)
        own -> light
        else -> accent
    }

    fun marker(
        g: GuiGraphics, type: CommonMapMarkerType, x: Int, y: Int, own: Boolean, active: Boolean,
        alpha: Int = 255, side: MapUnitSide = MapUnitSide.FRIENDLY,
    ) {
        val color = when {
            !active -> 0xff8694a0.toInt()
            type == CommonMapMarkerType.TEAMMATE || type == CommonMapMarkerType.VEHICLE ||
                type == CommonMapMarkerType.BASE || type == CommonMapMarkerType.WOUNDED -> unitColor(side)
            type == CommonMapMarkerType.PLAYER_MARKER -> pinColor(side, own)
            type == CommonMapMarkerType.EVACUATION -> 0xff79de91.toInt()
            type == CommonMapMarkerType.POINT_OF_INTEREST -> 0xffda9cff.toInt()
            type == CommonMapMarkerType.CONTAINER -> 0xff87d8d1.toInt()
            type == CommonMapMarkerType.SQUAD -> 0xfff2ae50.toInt()
            else -> 0xffff7373.toInt()
        }
        when (type) {
            CommonMapMarkerType.TEAMMATE, CommonMapMarkerType.WOUNDED -> {
                g.fill(x - 7, y - 5, x + 7, y + 5, ink)
                g.fill(x - 6, y - 4, x + 6, y + 4, color)
                if (type == CommonMapMarkerType.WOUNDED) {
                    for (i in 0..3) {
                        val lower = y + 3 - i
                        val upper = y - 4 + i
                        g.fill(x - 6 + i, lower, x - 4 + i, lower + 1, light)
                        g.fill(x + 4 - i, upper, x + 6 - i, upper + 1, light)
                    }
                } else {
                    for (i in 0..7) {
                        val dx = (i * 10 + 3) / 7
                        g.fill(x - 6 + dx, y + 3 - i, x - 4 + dx, y + 4 - i, light)
                    }
                }
            }
            CommonMapMarkerType.VEHICLE -> {
                g.fill(x - 8, y - 6, x + 8, y + 6, ink)
                g.fill(x - 7, y - 5, x + 7, y + 5, color)
                // Armoured unit symbol, with a white outline on the viewer's own vehicle.
                for (offset in listOf(-3, 2)) g.fill(x - 4, y + offset, x + 4, y + offset + 1, light)
                g.fill(x - 5, y - 2, x - 4, y + 2, light)
                g.fill(x + 4, y - 2, x + 5, y + 2, light)
                if (own) g.renderOutline(x - 9, y - 7, 18, 14, light)
            }
            CommonMapMarkerType.BASE -> {
                g.fill(x - 6, y - 6, x + 7, y + 7, ink)
                g.fill(x - 5, y - 5, x + 6, y + 6, color)
                g.renderOutline(x - 2, y - 2, 5, 5, light)
            }
            CommonMapMarkerType.PLAYER_MARKER -> {
                // Use disjoint spans to avoid accumulating alpha in overlapping parts of a fading pin.
                val border = fade(ink, alpha)
                val fill = fade(color, alpha)
                val rim = if (own && side != MapUnitSide.FRIENDLY) fade(light, alpha) else border
                g.fill(x - 3, y - 11, x + 4, y - 10, rim)
                g.fill(x - 3, y - 4, x + 4, y - 3, border)
                g.fill(x - 2, y - 10, x + 3, y - 8, fill)
                g.fill(x - 2, y - 6, x + 3, y - 4, fill)
                g.fill(x - 1, y - 8, x + 2, y - 6, border)
                for (side in -1..1 step 2) {
                    fun stripe(dx: Int, top: Int, end: Int, tint: Int) {
                        val u = x + side * dx
                        g.fill(u, y + top, u + 1, y + end, tint)
                    }
                    stripe(4, -10, -4, border)
                    stripe(3, -10, -9, border)
                    stripe(3, -9, -5, fill)
                    stripe(3, -5, -4, border)
                    stripe(2, -8, -6, fill)
                    stripe(1, -3, 0, border)
                }
                g.fill(x, y - 3, x + 1, y, fill)
                g.fill(x - 1, y, x + 2, y + 1, border)
            }
            CommonMapMarkerType.CONTAINER -> {
                g.fill(x - 5, y - 4, x + 6, y + 5, ink)
                g.renderOutline(x - 4, y - 3, 9, 7, color)
                g.fill(x - 1, y - 3, x + 2, y, color)
            }
            CommonMapMarkerType.EVACUATION, CommonMapMarkerType.ENEMY_ACTIVITY -> {
                val direction = if (type == CommonMapMarkerType.EVACUATION) 1 else -1
                for (i in 0..4) {
                    val line = y + direction * (i - 2)
                    g.fill(x - i, line, x + i + 1, line + 1, color)
                }
                g.fill(x - 4, y + direction * 4, x + 5, y + direction * 4 + 1, color)
            }
            CommonMapMarkerType.POINT_OF_INTEREST, CommonMapMarkerType.SQUAD -> {
                for (i in -5..5) {
                    val half = 5 - kotlin.math.abs(i)
                    g.fill(x - half, y + i, x + half + 1, y + i + 1, color)
                }
                g.fill(x - 1, y - 1, x + 2, y + 2, ink)
            }
        }
    }

    fun square(g: GuiGraphics, x: Int, y: Int, side: Int, trigger: Boolean) {
        val edge = if (trigger) yellow else blue
        val length = min(if (trigger) 6 else 9, side / 3)
        g.fill(x, y, x + side, y + side, if (trigger) 0x8fffc800.toInt() else 0x3e107aff)
        g.renderOutline(x - 1, y - 1, side + 2, side + 2, 0x92081d30.toInt())
        g.renderOutline(x, y, side, side, edge)
        if (length < 2) return
        for (u in listOf(x, x + side - 2)) {
            for (v in listOf(y, y + side - 2)) {
                val left = if (u == x) x else x + side - length
                val top = if (v == y) y else y + side - length
                g.fill(u, top, u + 2, top + length, edge)
                g.fill(left, v, left + length, v + 2, edge)
            }
        }
    }

    fun flag(g: GuiGraphics, x: Int, y: Int) {
        g.fill(x - 5, y - 7, x - 2, y + 7, ink)
        g.fill(x - 4, y - 7, x + 4, y + 1, ink)
        g.fill(x + 2, y - 6, x + 6, y + 2, ink)
        g.fill(x - 4, y - 6, x - 3, y + 6, light)
        g.fill(x - 3, y - 6, x + 3, y, yellow)
        g.fill(x + 2, y - 5, x + 5, y + 1, yellow)
        g.fill(x + 1, y - 5, x + 2, y, 0xffcf9417.toInt())
    }

    fun player(g: GuiGraphics, x: Int, y: Int, yaw: Float) {
        val pose = g.pose()
        pose.pushPose()
        pose.translate(x.toDouble(), y.toDouble(), 0.0)
        pose.mulPose(Axis.ZP.rotationDegrees(180f + yaw))
        pose.scale(1.08f, 1.08f, 1f)
        for (i in -5..5) {
            val d = kotlin.math.abs(i)
            g.fill(i - 1, -8 + d * 2, i + 2, 5 + d / 2, ink)
        }
        for (i in -4..4) {
            val d = kotlin.math.abs(i)
            g.fill(i, -5 + d * 2, i + 1, 3 + d / 2, light)
        }
        pose.popPose()
    }
}
