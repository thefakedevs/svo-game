package ru.lavafrai.svogame.gameMod.common.client.map

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.WidgetSprites
import net.minecraft.resources.ResourceLocation

/** Inventory-sized slots and vanilla widgets, including any replacements from the active pack. */
internal object TabletFrame {
    const val RAIL = 7
    val light = 0xffffffff.toInt()
    val ink = 0xff383838.toInt()
    val secondary = 0xff454545.toInt()
    val hover = 0xffe6e6e6.toInt()
    val accent = 0xffffff9e.toInt()
    val warning = 0xff8a281d.toInt()
    private val edge = 0xff101010.toInt()
    private val face = 0xffc6c6c6.toInt()
    private val shadow = 0xff555555.toInt()
    private val recessed = 0xff818181.toInt()
    private val badge = 0xff181e1c.toInt()
    private val white = 0xffecefe9.toInt()
    private val orange = 0xfff7a41d.toInt()
    private fun sprite(id: String) = ResourceLocation.withDefaultNamespace("widget/" + id)
    private val buttons = WidgetSprites(sprite("button"), sprite("button_disabled"), sprite("button_highlighted"))
    private val checks = WidgetSprites(sprite("checkbox_selected"), sprite("checkbox"),
        sprite("checkbox_selected_highlighted"), sprite("checkbox_highlighted"))

    fun slot(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int) {
        g.fill(x, y, x + w, y + h, recessed)
        g.fill(x, y, x + w - 1, y + 1, shadow)
        g.fill(x, y + 1, x + 1, y + h - 1, shadow)
        g.fill(x + 1, y + h - 1, x + w, y + h, light)
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, light)
    }

    fun key(g: GuiGraphics, x: Int, y: Int, w: Int, h: Int, over: Boolean = false, down: Boolean = false) {
        g.flush()
        g.blitSprite(buttons.get(!down, over), x, y, w, h)
    }

    fun checkbox(g: GuiGraphics, x: Int, y: Int, enabled: Boolean, over: Boolean) {
        g.flush()
        g.blitSprite(checks.get(enabled, over), x, y, 14, 14)
    }

    /** SVO mark at its native 14×8 grid, with a one-pixel gap around the slash. */
    fun brand(g: GuiGraphics) {
        slot(g, 5, 3, 18, 18)
        g.fill(6, 4, 22, 20, badge)
        for (row in 0..7) {
            val x = 15 - (row * 5 + 3) / 7
            val y = 8 + row
            g.fill(7, y, x - 1, y + 1, white)
            g.fill(x, y, x + 3, y + 1, orange)
            g.fill(x + 4, y, 21, y + 1, white)
        }
    }

    /** Stepped outer silhouette and a two-pixel bevel. The terrain projection stays unscaled. */
    fun chassis(g: GuiGraphics, width: Int, height: Int, top: Int, bottom: Int) {
        g.fill(0, 0, width, top, face)
        g.fill(0, bottom, width, height, face)
        g.fill(0, top, RAIL, bottom, face)
        g.fill(width - RAIL, top, width, bottom, face)
        g.renderOutline(0, 0, width, height, edge)
        g.fill(3, 1, width - 3, 3, light)
        g.fill(1, 3, 3, height - 3, light)
        g.fill(width - 3, 3, width - 1, height - 3, shadow)
        g.fill(3, height - 3, width - 3, height - 1, shadow)
        for (x in intArrayOf(0, width - 3)) {
            for (y in intArrayOf(0, height - 3)) {
                val dx = if (x == 0) 1 else -1
                val dy = if (y == 0) 1 else -1
                val cx = if (dx == 1) x else x + 3
                val cy = if (dy == 1) y else y + 3
                g.fill(cx, cy, cx + 3 * dx, cy + 2 * dy, edge)
                g.fill(cx, cy, cx + 2 * dx, cy + 3 * dy, edge)
                g.fill(cx + 2 * dx, cy + 2 * dy, cx + 3 * dx, cy + 3 * dy, if (y == 0) light else shadow)
            }
        }
        g.fill(RAIL - 1, top - 1, width - RAIL, top, shadow)
        g.fill(RAIL - 1, top, RAIL, bottom, shadow)
        g.fill(width - RAIL, top, width - RAIL + 1, bottom + 1, light)
        g.fill(RAIL, bottom, width - RAIL, bottom + 1, light)
    }

    fun layers(g: GuiGraphics, x: Int, y: Int, tint: Int) {
        for (i in 0..2) {
            val top = y + i * 3
            g.fill(x, top, x + 9, top + 3, ink)
            g.fill(x + 1, top, x + 8, top + 2, tint)
        }
    }

    fun menu(g: GuiGraphics, width: Int, top: Int, bottom: Int) {
        g.fill(8, top, width + 8, bottom, edge)
        g.fill(9, top + 1, width + 7, bottom - 1, face)
        g.fill(9, top + 1, width + 6, top + 3, light)
        g.fill(9, top + 2, 11, bottom - 2, light)
        g.fill(width + 5, top + 2, width + 7, bottom - 2, shadow)
        g.fill(10, bottom - 3, width + 7, bottom - 1, shadow)
    }
}
