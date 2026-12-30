package ru.lavafrai.svogame.gameMod.common.client.compass

import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import ru.lavafrai.svogame.gameMod.common.client.compass.CompassLayout.Icon
import ru.lavafrai.svogame.gameMod.common.client.map.MapSymbols
import ru.lavafrai.svogame.gameMod.common.map.network.CompassKind
import kotlin.math.abs
import kotlin.math.sign

/** Same 182-pixel footprint as BossHealthOverlay. Never cancels or redraws a vanilla bar. */
internal class CompassRenderer(private val gui: GuiGraphics, private val font: Font) {
    private val centre = gui.guiWidth() / 2

    @Suppress("DEPRECATION") // Batch the small GUI fills, as on the tactical map.
    fun draw(course: Double, bossBottom: Int, bossRight: Int, icons: List<Icon>) {
        val y = maxOf(18, bossBottom + 1)
        if (y + 40 > gui.guiHeight() / 2 - 5) return
        val digits = bearings[CompassLayout.degrees(course)]
        val digitWidth = font.width("0")
        // The numeric readout stays outside the moving tape, even across 359 -> 000.
        val start = if (bossBottom > 0) bossRight + 6 else centre - font.width("000°") / 2
        val baseline = if (bossBottom > 0) bossBottom - 7 else 5
        gui.drawManaged {
            for (i in digits.indices) {
                gui.drawString(font, digits[i], start + digitWidth * i, baseline, 0xffe6e6e6.toInt(), true)
            }
            scale(course, y)
            if (icons.isNotEmpty()) markers(y + 18, icons)
        }
    }

    private fun scale(course: Double, y: Int) {
        for (deg in 0 until 360 step 15) {
            val offset = CompassLayout.offset(deg.toDouble(), course)
            if (abs(offset) > CompassLayout.HALF_WIDTH) continue
            val x = centre + offset
            val named = deg % 45 == 0
            val color = when {
                deg == 0 -> RED
                named -> WHITE
                else -> 0xffdddddd.toInt()
            }
            if (abs(offset) >= 6) {
                val length = if (named) 5 else 2
                rect(x + 1, y + 1, 1, length, SHADE)
                rect(x, y, 1, length, color)
            }
            if (!named) continue
            val name = directions[deg / 45]
            val half = font.width(name) / 2
            if (abs(offset) + half <= CompassLayout.HALF_WIDTH + 1)
                gui.drawString(font, name, x - half, y + 7, color, true)
        }
        for (i in 0..3) rect(centre - 2 + i, y + i + 1, 7 - 2 * i, 1, SHADE)
        for (i in 0..3) rect(centre - 3 + i, y + i, 7 - 2 * i, 1, RED)
    }

    private fun markers(y: Int, icons: List<Icon>) {
        val occupied = icons.mapTo(mutableListOf()) { it.offset - 6..it.offset + 6 }
        val labels = mutableListOf<IntRange>()
        for (icon in icons) {
            val x = centre + icon.offset
            val tint = when (icon.kind) {
                CompassKind.FLAG -> GOLD
                CompassKind.EVACUATION -> GREEN
                CompassKind.PERSONAL -> MapSymbols.fade(MapSymbols.light, icon.alpha)
                CompassKind.WOUNDED -> WHITE
            }
            if (icon.clipped) arrow(x, y + 5, icon.offset.sign, tint, icon.alpha)
            when (icon.kind) {
                CompassKind.FLAG -> symbol(x, y, pennant, MapSymbols.ink, MapSymbols.yellow)
                CompassKind.PERSONAL -> symbol(x, y, drop, MapSymbols.fade(MapSymbols.ink, icon.alpha), tint)
                CompassKind.WOUNDED -> {
                    gui.blitSprite(heartSlot, x - 4, y + 1, 9, 9)
                    gui.blitSprite(halfHeart, x - 4, y + 1, 9, 9)
                }
                CompassKind.EVACUATION -> {
                    for (i in 0..4) rect(x - i, y + i + 2, i * 2 + 1, 1, GREEN)
                    rect(x - 4, y + 10, 9, 1, GREEN)
                }
            }
            if (icon.extra > 0) count(icon, y, occupied)
            if (!icon.showDistance || icon.alpha < 5) continue
            val label = icon.distance.toString() + " " + metre.string
            val half = font.width(label) / 2 + 2
            val range = x - half..x + half
            if (labels.none { it.overlaps(range) }) {
                gui.drawString(font, label, x - font.width(label) / 2, y + 12, tint, true)
                labels.add(range)
            }
        }
    }

    private fun count(icon: Icon, y: Int, occupied: MutableList<IntRange>) {
        val text = "+" + icon.extra
        val half = font.width(text) / 2 + 1
        val firstSide = if (icon.offset > 42) -1 else 1
        for (side in intArrayOf(firstSide, -firstSide)) {
            val pos = icon.offset + side * (half + 7)
            if (abs(pos) + half > CompassLayout.EDGE + 6 || (icon.clipped && side * icon.offset > 0)) continue
            val range = pos - half..pos + half
            if (occupied.any { it.overlaps(range) }) continue
            gui.drawString(font, text, centre + pos - font.width(text) / 2, y + 1, WHITE, true)
            occupied.add(range)
            return
        }
    }

    private fun IntRange.overlaps(other: IntRange) = first <= other.last && last >= other.first

    // Disjoint runs keep the outline and fill at the same opacity while the pin fades.
    private fun symbol(x: Int, y: Int, rows: Array<String>, outline: Int, fill: Int) {
        val left = x - rows[0].length / 2
        for (dy in rows.indices) {
            val row = rows[dy]
            var start = 0
            while (start < row.length) {
                val cell = row[start]
                var end = start + 1
                while (end < row.length && row[end] == cell) end++
                if (cell != '.') rect(left + start, y + dy, end - start, 1, if (cell == '#') outline else fill)
                start = end
            }
        }
    }

    private fun arrow(x: Int, y: Int, sign: Int, color: Int, alpha: Int) {
        val start = x + sign * 7
        for (i in 0..3) rect(start + i * sign + 1, y - 2 + i, 1, 7 - i * 2, MapSymbols.fade(SHADE, alpha))
        for (i in 0..3) rect(start + i * sign, y - 3 + i, 1, 7 - i * 2, color)
    }

    private fun rect(x: Int, y: Int, width: Int, height: Int, color: Int) =
        gui.fill(x, y, x + width, y + height, color)

    companion object {
        private const val WHITE = -1
        private val RED = 0xffff5555.toInt()
        private val SHADE = 0xff3f3f3f.toInt()
        private val GOLD = 0xffffff55.toInt()
        private val GREEN = 0xff79de91.toInt()
        private val heartSlot = ResourceLocation.withDefaultNamespace("hud/heart/container")
        private val halfHeart = ResourceLocation.withDefaultNamespace("hud/heart/half")
        private val pennant = arrayOf(
            "####.......",
            "#+++###....",
            "#++++++###.",
            "#+++++++++#",
            "#++++++###.",
            "#+++###....",
            "#+##.......",
            "#+#........",
            "#+#........",
            "#+#........",
            "###........",
        )
        private val drop = arrayOf(
            "..#####..",
            ".#+++++#.",
            "#+++++++#",
            "#++###++#",
            "#++###++#",
            "#++###++#",
            ".#+++++#.",
            ".#+++++#.",
            "..#+++#..",
            "...#+#...",
            "....#....",
        )
        private val directions = listOf("n", "ne", "e", "se", "s", "sw", "w", "nw")
            .map { Component.translatable("svocraft.compass." + it) }
        private val metre = Component.translatable("svocraft.compass.m")
        private val bearings = Array(360) { n -> (n.toString().padStart(3, '0') + "°").map(Char::toString) }
    }
}
