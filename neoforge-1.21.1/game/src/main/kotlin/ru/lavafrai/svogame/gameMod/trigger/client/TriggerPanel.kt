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
    private val clock = state.shift?.let {
        (it.seconds / 60).toString().padStart(2, '0') + ":" + (it.seconds % 60).toString().padStart(2, '0')
    }
    // Both phases and both personal captions use the same bounds, even while the strip is hidden.
    private val clockWidth = if (clock == null) 0 else font.width(clock) + 8
    private val minWidth = maxOf(
        24 + font.width(goal) + (cash?.let(font::width) ?: 0),
        if (clock != null) maxOf(font.width(SHIFT), font.width(STOP)) + 10 + clockWidth else 0,
        if (own != null) maxOf(font.width(HOT_ZONE), font.width(ON_POINT)) + 23 else 0,
    )

    private fun size(layout: Layout): Pair<Int, Int> {
        val n = rows.size
        val width: Int
        val height: Int
        when (layout) {
            Layout.COLUMNS -> {
                val slot = maxOf(if (n == 3) 36 else 44, scoreWidth + 10, countWidth + 18,
                    ceil((minWidth + 2.0) / n).toInt())
                width = slot * n - 2
                height = 53
            }
            Layout.ROWS -> {
                width = maxOf(minWidth, nameWidth + countWidth + scoreWidth + 39)
                height = 15 + n * 16
            }
            Layout.COMPACT -> {
                width = maxOf(minWidth, scoreWidth + countWidth + 29, 72)
                height = 14 + n * 12
            }
        }
        return width to height
    }

    fun draw(layout: Layout, player: LocalPlayer) {
        val (width, scoresHeight) = size(layout)
        val height = scoresHeight + (if (clock != null) 16 else 0) + (if (own != null) 15 else 0)
        val w = gui.guiWidth()
        val h = gui.guiHeight()
        val pixels = Minecraft.getInstance().window.guiScale.toFloat()
        // Reserve headroom for the compass, a vertical strip for the flight ladder and the entire
        // lower half for weapons, ammo, passenger list and action bar. Prefer whole physical pixels.
        val mounted = player.isPassenger
        val preferredTop = if (mounted) maxOf(29, (h * .09f).roundToInt()) else maxOf(54, (h * .20f).roundToInt())
        val bottom = h / 2f - if (mounted) 61 else 12
        val room = bottom - if (mounted) 27 else 40
        val fit = minOf(1f, w * .25f / width, h * .185f / scoresHeight, room / height)
        val scale = maxOf(1f, floor(fit * pixels)) / pixels
        val top = minOf(preferredTop, floor(bottom - height * scale).toInt())
        // The tall launcher sight can reach the right margin at narrow aspect ratios.
        val left = !mounted && w < 1.56f * h && player.mainArm == HumanoidArm.RIGHT
        val edge = if (mounted) maxOf(7, (w * .06f).roundToInt()) else 7
        val x = if (left) edge else (w - edge - width * scale).roundToInt()
        paint(layout, x, top, scale, width, scoresHeight)
    }

    fun paint(layout: Layout, x: Int, y: Int, scale: Float = 1f, width: Int = size(layout).first,
              scoresHeight: Int = size(layout).second) {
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
            footer(width, scoresHeight + 1)
        } finally {
            pose.popPose()
        }
    }

    private fun footer(width: Int, y: Int) {
        var top = y
        val shift = state.shift
        if (shift != null && clock != null) {
            val split = width - clockWidth
            box(0, top, split, 15, CLOCK_BACK)
            box(split, top, clockWidth, 15, when {
                shift.warning -> ORANGE
                shift.moving -> MOVING
                else -> WAITING
            })
            text(if (shift.moving) STOP else SHIFT, 5, top + 4, WHITE)
            text(clock, split + 4, top + 4, when {
                shift.warning -> DARK
                shift.moving -> ICE
                else -> WHITE
            })
            top += 16
        }
        val tint = accent ?: return
        val inSquare = state.zone == TriggerZone.TRIGGER
        val label = if (inSquare) ON_POINT else HOT_ZONE
        val left = (width - font.width(label) - 13) / 2
        box(0, top, width, 14, tint)
        if (inSquare) flag(left, top + 3, DARK) else zoneIcon(left, top + 3)
        text(label, left + 13, top + 3, DARK)
    }

    private fun zoneIcon(x: Int, y: Int) {
        for (i in 0..1) for (j in 0..1) {
            box(x + i * 6, y + j * 8, 3, 1, DARK)
            box(x + i * 8, y + j * 6, 1, 3, DARK)
        }
        box(x + 3, y + 4, 3, 1, DARK)
        box(x + 4, y + 3, 1, 3, DARK)
    }

    private fun flag(x: Int, y: Int, ink: Int) {
        box(x, y, 1, 8, ink)
        box(x + 1, y, 5, 4, ink)
        box(x + 6, y + 1, 1, 2, ink)
    }

    private fun header(width: Int) {
        box(0, 0, width, 13, BACK)
        // The flag matches the current objective on the tactical map.
        flag(5, 3, GOLD)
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
        private const val SHIFT = "Смещение через"
        private const val STOP = "До остановки"
        private const val HOT_ZONE = "Горячая зона"
        private const val ON_POINT = "Вы на точке"
        private const val CLOCK_BACK = 0xE00C1215.toInt()
        private const val WAITING = 0xFF2F3D44.toInt()
        private const val MOVING = 0xFF27495A.toInt()
        private const val ORANGE = 0xFFFFA457.toInt()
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
