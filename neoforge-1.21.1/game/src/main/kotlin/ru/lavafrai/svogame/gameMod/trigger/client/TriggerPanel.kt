package ru.lavafrai.svogame.gameMod.trigger.client

import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.world.entity.HumanoidArm
import ru.lavafrai.svogame.gameMod.trigger.TriggerHudPacket
import ru.lavafrai.svogame.gameMod.trigger.TriggerZone
import ru.lavafrai.svogame.gameMod.trigger.client.TriggerHudSettings.Highlight
import ru.lavafrai.svogame.gameMod.trigger.client.TriggerHudSettings.Layout
import ru.lavafrai.svogame.shared.models.match.TriggerSides
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** A single layout pass for all side counts. Scores, occupants and wallet never share a column. */
class TriggerPanel(
    private val gui: GuiGraphics,
    private val font: Font,
    private val state: TriggerHudPacket,
    private val cash: String?,
    private val highlight: Highlight = TriggerHudSettings.highlight.get(),
) {
    private val own = state.own
    private val accent = when (state.zone) {
        TriggerZone.OUTSIDE -> null
        TriggerZone.HOT -> ICE
        TriggerZone.TRIGGER -> GOLD
    }
    private val rows = state.rows
    private val goal = state.limit.toString()
    private val countWidth = rows.maxOf { font.width(it.players.toString()) }.coerceAtLeast(font.width("00"))
    private val scoreWidth = maxOf(font.width(goal), rows.maxOf { font.width(it.score.toString()) })
    private val nameWidth = rows.maxOf { font.width(TriggerSides.names.getValue(it.side)) }
    private val headerWidth = 24 + font.width(goal) + (cash?.let(font::width) ?: 0)

    private fun size(layout: Layout): Pair<Int, Int> {
        val n = rows.size
        val width: Int
        val height: Int
        when (layout) {
            Layout.COLUMNS -> {
                val slot = maxOf(if (n == 3) 36 else 44, scoreWidth + 10, countWidth + 18,
                    ceil((headerWidth + 2.0) / n).toInt())
                width = slot * n - 2
                height = 53
            }
            Layout.ROWS -> {
                width = maxOf(headerWidth, nameWidth + countWidth + scoreWidth + 39)
                height = 15 + n * 16
            }
            Layout.COMPACT -> {
                width = maxOf(headerWidth, scoreWidth + countWidth + 29, 72)
                height = 14 + n * 12
            }
        }
        return width to height
    }

    fun draw(layout: Layout, player: LocalPlayer) {
        val (width, height) = size(layout)
        val w = gui.guiWidth()
        val h = gui.guiHeight()
        val pixels = Minecraft.getInstance().window.guiScale.toFloat()
        // Reserve headroom for the compass, a vertical strip for the flight ladder and the entire
        // lower half for weapons, ammo, passenger list and action bar. Prefer whole physical pixels.
        val mounted = player.isPassenger
        val top = if (mounted) maxOf(29, (h * .09f).roundToInt()) else maxOf(54, (h * .20f).roundToInt())
        val room = if (mounted) h / 2f - 61 - top else h / 2f - 12 - top
        val fit = minOf(1f, w * .23f / width, h * .185f / height)
        val scale = minOf(maxOf(1f, floor(fit * pixels)) / pixels, fit, room / height).coerceAtLeast(.4f)
        // The tall launcher sight can reach the right margin at narrow aspect ratios.
        val left = !mounted && w < 1.56f * h && player.mainArm == HumanoidArm.RIGHT
        val edge = if (mounted) maxOf(7, (w * .06f).roundToInt()) else 7
        val x = if (left) edge else (w - edge - width * scale).roundToInt()
        paint(layout, x, top, scale, width)
    }

    fun paint(layout: Layout, x: Int, y: Int, scale: Float = 1f, width: Int = size(layout).first) {
        val pose = gui.pose()
        pose.pushPose()
        try {
            pose.translate(x.toDouble(), y.toDouble(), 0.0)
            pose.scale(scale, scale, 1f)
            header(width)
            when (layout) {
                Layout.COLUMNS -> columns(width)
                Layout.ROWS -> lines(width, compact = false)
                Layout.COMPACT -> lines(width, compact = true)
            }
        } finally {
            pose.popPose()
        }
    }

    private fun header(width: Int) {
        box(0, 0, width, 13, BACK)
        // The flag matches the current objective on the tactical map.
        box(5, 3, 1, 8, GOLD)
        box(6, 3, 5, 4, GOLD)
        box(11, 4, 1, 2, GOLD)
        text(goal, 16, 3, WHITE)
        if (cash != null) text(cash, width - font.width(cash) - 5, 3,
            if (cash.startsWith("-")) DEBT else MONEY)
    }

    private fun columns(width: Int) {
        val stride = (width + 2) / rows.size
        val w = stride - 2
        rows.forEachIndexed { index, row ->
            val x = index * stride
            val side = color(row.side)
            val chosen = row.side == own
            val score = row.score.toString()
            val count = row.players.toString()
            box(x, 15, w, 23, tile(row.side))
            box(x, 15, w, 3, side)
            if (chosen) chevron(x + w / 2, 15)
            text(score, x + (w - font.width(score)) / 2, 23, WHITE, shadow = true)
            progress(x + 2, 34, w - 4, row.score, side)
            val card = if (chosen && highlight == Highlight.CARD) accent else null
            val ink = if (card == null) WHITE else DARK
            box(x, 39, w, 13, card ?: if (chosen) OWN else BACK)
            val left = x + (w - font.width(count) - 10) / 2
            person(left, 41, ink)
            text(count, left + 10, 42, ink)
            if (chosen && highlight == Highlight.FRAME && accent != null)
                gui.renderOutline(x, 15, w, 37, accent)
        }
    }

    private fun lines(width: Int, compact: Boolean) {
        rows.forEachIndexed { index, row ->
            val y = 14 + index * if (compact) 12 else 16
            val textY = y + if (compact) 2 else 3
            val chosen = row.side == own
            val side = color(row.side)
            val score = row.score.toString()
            val count = row.players.toString()
            val countX = width - countWidth - 14
            box(0, y, width, if (compact) 11 else 15, if (chosen) OWN else BACK)
            box(0, y, 3, if (compact) 11 else 15, side)
            if (chosen) {
                box(3, textY + 1, 1, 5, WHITE)
                box(4, textY + 2, 1, 3, WHITE)
                box(5, textY + 3, 1, 1, WHITE)
            }
            if (!compact) {
                text(TriggerSides.names.getValue(row.side), 9, textY, side)
                progress(8, y + 12, width - 12, row.score, side)
            }
            text(score, if (compact) 10 else countX - 7 - font.width(score), textY, if (compact) side else WHITE)
            val card = if (chosen && highlight == Highlight.CARD) accent else null
            val ink = if (card == null) WHITE else DARK
            if (card != null) box(countX - 2, textY - 2, width - countX + 1, 11, card)
            person(countX, textY - 1, ink)
            text(count, width - 4 - font.width(count), textY, ink)
            if (chosen && highlight == Highlight.FRAME && accent != null)
                gui.renderOutline(0, y, width, if (compact) 11 else 15, accent)
        }
    }

    private fun progress(x: Int, y: Int, width: Int, score: Int, tint: Int) {
        box(x, y, width, 2, 0x90060909.toInt())
        if (score > 0) box(x, y, (score.toLong() * width / state.limit).toInt().coerceIn(1, width), 2, tint)
    }

    private fun person(x: Int, y: Int, ink: Int) {
        box(x + 2, y, 3, 3, ink)
        box(x + 1, y + 4, 5, 1, ink)
        box(x, y + 5, 7, 3, ink)
    }

    private fun chevron(cx: Int, y: Int) {
        for (i in 0..3) box(cx - 3 + i, y + i, 7 - 2 * i, 1, WHITE)
    }

    private fun box(x: Int, y: Int, w: Int, h: Int, color: Int) = gui.fill(x, y, x + w, y + h, color)
    private fun text(s: String, x: Int, y: Int, color: Int, shadow: Boolean = false) =
        gui.drawString(font, s, x, y, color, shadow)

    private fun color(side: String) = when (side) {
        "red" -> 0xFFFF7868.toInt()
        "green" -> 0xFF8CDB78.toInt()
        else -> 0xFF63BDFF.toInt()
    }

    private fun tile(side: String) = when (side) {
        "red" -> 0xDC80291F.toInt()
        "green" -> 0xDC235A2E.toInt()
        else -> 0xDC104E83.toInt()
    }

    companion object {
        private const val BACK = 0xCE0C1215.toInt()
        private const val OWN = 0xED2F3D44.toInt()
        private const val WHITE = 0xFFFAFCFD.toInt()
        private const val DARK = 0xFF10202A.toInt()
        private const val ICE = 0xFF92DFFF.toInt()
        private const val GOLD = 0xFFFFDB59.toInt()
        private const val MONEY = 0xFFA3E3AB.toInt()
        private const val DEBT = 0xFFFF8779.toInt()
    }
}
