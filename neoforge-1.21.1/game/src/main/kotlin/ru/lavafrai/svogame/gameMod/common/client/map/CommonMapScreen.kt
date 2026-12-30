package ru.lavafrai.svogame.gameMod.common.client.map

import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.neoforged.neoforge.network.PacketDistributor
import org.lwjgl.glfw.GLFW
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarker
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerType
import ru.lavafrai.svogame.gameMod.common.map.mapVehicle
import ru.lavafrai.svogame.gameMod.common.map.network.CommonMapNetwork
import ru.lavafrai.svogame.gameMod.common.map.network.MapFaction
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportReply
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportRequest
import ru.lavafrai.svogame.gameMod.common.map.network.MapTeleportStatus
import java.util.Locale
import kotlin.math.*
import ru.lavafrai.svogame.gameMod.common.client.map.CommonMapClientState as state
import ru.lavafrai.svogame.gameMod.common.client.map.MapSymbols as symbols
import ru.lavafrai.svogame.gameMod.common.client.map.TabletFrame as frame

class CommonMapScreen() : Screen(Component.translatable("item.svocraft.map")) {
    private val view = state.viewport
    private var detached = false
    private var userClose = false
    var isMapInteractive = false
        private set
    private var pointerX = -1
    private var pointerY = -1
    private var layersOpen = false
    private var selectorOpen = false
    private val limits get() = state.boundaries
    private var grid = true
    private var layers = emptyList<CommonMapMarkerType>()
    private var panelScroll = 0
    private var press: Pair<Double, Double>? = null
    private var dragging = false
    private val clicks = MapClickGesture()
    private var teleportSession = 0L
    // Keep OP double-click recognition in a seat so a blocked teleport does not consume a map pin.
    private val teleportEnabled get() = teleportSession != 0L && state.mapTexture != null && view.bounds == state.bounds
    private val riding get() = Minecraft.getInstance().player?.isPassenger == true
    private var notice = ""
    private var noticeUntil = 0L
    private var staticTexture: ResourceLocation? = null
    private val layerButtonX get() = if (width >= 420) 145 else 65
    private val panelWidth get() = min(178, width - 16)
    private val rows get() = layers.size + 1 + if (limits.rules != null) 1 else 0
    private val selectX get() = layerButtonX + 56
    private val selectWidth get() = min(116, zoomX - selectX - 4)
    private val selectBottom get() = HEADER + 8 + limits.choices.size * ROW
    private val visibleRows get() = min(rows, max(1, (view.bottom - HEADER - 12) / ROW))
    private val panelBottom get() = HEADER + 8 + visibleRows * ROW
    private val zoomX get() = width - 104

    override fun added() {
        super.added()
        MapTablet.raise()
    }

    override fun init() {
        super.init()
        clicks.cancel()
        press = null
        view.layout(width, HEADER, height - FOOTER, state.bounds)
        val texture = ResourceLocation.fromNamespaceAndPath(SvoGameIds.MOD_ID, "textures/gui/event_map/map.png")
        staticTexture = texture.takeIf { Minecraft.getInstance().resourceManager.getResource(it).isPresent }
    }

    override fun isPauseScreen() = false

    internal fun teleportReply(reply: MapTeleportReply) {
        if (detached || reply.session == 0L ||
            (reply.status != MapTeleportStatus.ENABLE && reply.session != teleportSession)) return
        when (reply.status) {
            MapTeleportStatus.ENABLE, MapTeleportStatus.REVOKE -> {
                clicks.cancel()
                press = null
                noticeUntil = 0L
                teleportSession = if (reply.status == MapTeleportStatus.ENABLE) reply.session else 0L
            }
            MapTeleportStatus.ARRIVED -> {
                clicks.cancel()
                closeImmediately()
            }
            else -> showNotice("teleport_" + reply.status.name.lowercase())
        }
    }

    private fun showNotice(key: String) {
        notice = text(key)
        noticeUntil = Util.getMillis() + 2400
    }

    private fun removeMarker() {
        if (state.allowMarkers) CommonMapNetwork.removePlayerMarker(state.mapId)
    }

    override fun tick() {
        super.tick()
        if (!Minecraft.getInstance().isWindowActive || !teleportEnabled) clicks.cancel()
        else if (clicks.single(Util.getMillis())) removeMarker()
    }

    override fun keyPressed(code: Int, scan: Int, modifiers: Int): Boolean {
        val key = CommonMapClient.key
        if (key.matches(code, scan) && key.keyModifier.isActive(key.keyConflictContext)) {
            CommonMapClient.input(GLFW.GLFW_PRESS)
            return true
        }
        return super.keyPressed(code, scan, modifiers)
    }

    override fun keyReleased(code: Int, scan: Int, modifiers: Int): Boolean {
        if (CommonMapClient.key.matches(code, scan)) {
            CommonMapClient.input(GLFW.GLFW_RELEASE)
            return true
        }
        return super.keyReleased(code, scan, modifiers)
    }

    /** A removed screen from a previous world must not send a packet on the new connection. */
    internal fun detach() { detached = true }

    override fun onClose() {
        userClose = true
        super.onClose()
    }

    internal fun closeImmediately() = super.onClose()

    override fun removed() {
        isMapInteractive = false
        if (userClose && !detached) MapTablet.lower(this) else MapTablet.clear()
        if (!detached) {
            CommonMapClient.removed()
            if (Minecraft.getInstance().connection != null) {
                if (teleportEnabled && clicks.single(Util.getMillis(), closing = true)) removeMarker()
                CommonMapNetwork.closeMap()
            }
        }
        super.removed()
    }

    override fun render(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        pointerX = mouseX
        pointerY = mouseY
        isMapInteractive = !MapTablet.opening(g, this)
        if (isMapInteractive) drawPage(g, interactive = true)
    }

    internal fun drawPage(g: GuiGraphics, interactive: Boolean) {
        val mouseX = if (interactive) pointerX else -1
        val mouseY = if (interactive) pointerY else -1
        if (state.bounds != view.bounds) {
            clicks.cancel()
            press = null
            view.layout(width, HEADER, height - FOOTER, state.bounds)
        }
        layers = CommonMapMarkerType.entries.filter { type ->
            when (type) {
                CommonMapMarkerType.TEAMMATE, CommonMapMarkerType.VEHICLE -> state.showTeammates
                CommonMapMarkerType.PLAYER_MARKER -> state.allowMarkers
                else -> state.markers.values.any { it.type == type }
            }
        }
        panelScroll = panelScroll.coerceIn(0, rows - visibleRows)
        if (!limits.selectable) selectorOpen = false
        g.fill(0, 0, width, height, 0xff202923.toInt())
        g.enableScissor(frame.RAIL, view.top, width - frame.RAIL, view.bottom)
        drawTerrain(g)
        // Shadowed grid text writes depth. Keep markers and controls above that plane.
        g.pose().pushPose()
        g.pose().translate(0f, 0f, 10f)
        val hovered = drawOverlays(g, mouseX, mouseY)
        g.disableScissor()
        g.pose().translate(0f, 0f, 10f)
        // Batch the pixel bevels and keycaps in a single managed GUI pass.
        @Suppress("DEPRECATION")
        g.drawManaged {
            frame.chassis(g, width, height, view.top, view.bottom)
            drawHeader(g, mouseX, mouseY)
            drawFooter(g)
            if (layersOpen) drawLayers(g, mouseX, mouseY)
            if (selectorOpen) drawSelector(g, mouseX, mouseY)
        }
        g.pose().popPose()
        if (hovered != null && !dragging && overMap(mouseX.toDouble(), mouseY.toDouble()) &&
            !overPanel(mouseX.toDouble(), mouseY.toDouble())) {
            val p = Minecraft.getInstance().player
            val lines = mutableListOf<Component>(Component.literal(hovered.label), Component.literal(position(hovered.x, hovered.z)))
            if (p != null) lines += Component.translatable("svocraft.map.distance", hypot(p.x - hovered.x, p.z - hovered.z).roundToInt())
            if (hovered.type == CommonMapMarkerType.VEHICLE && hovered.crew.isNotEmpty()) {
                lines += Component.translatable("svocraft.map.crew", hovered.crew.size)
                    .withStyle(net.minecraft.ChatFormatting.GOLD)
                val space = ((height - 28) / 10 - lines.size).coerceAtLeast(2)
                val count = if (hovered.crew.size > space) space - 1 else hovered.crew.size
                for (member in hovered.crew.take(count)) lines += Component.literal("  $member")
                if (count < hovered.crew.size) lines += Component.literal("  +${hovered.crew.size - count}")
            }
            g.renderComponentTooltip(font, lines, mouseX, mouseY)
        }
    }

    private fun drawTerrain(g: GuiGraphics) {
        val x0 = view.leftEdge.roundToInt()
        val y0 = view.topEdge.roundToInt()
        val x1 = view.rightEdge.roundToInt()
        val y1 = view.bottomEdge.roundToInt()
        val texture = state.mapTexture ?: staticTexture
        if (texture != null) {
            val b = view.bounds
            g.blit(texture, x0, y0, max(1, x1 - x0), max(1, y1 - y0), 0f, 0f,
                b.imageWidth, b.imageHeight, b.imageWidth, b.imageHeight)
        } else {
            g.fill(x0, y0, x1, y1, 0xff223543.toInt())
        }
        g.renderOutline(x0 - 1, y0 - 1, x1 - x0 + 2, y1 - y0 + 2, 0x6077909c)
        limits.draw(g, view)
        if (grid) {
            val step = view.gridStep()
            val firstX = (ceil(view.worldX(0.0) / step) * step).toInt()
            val firstZ = (ceil(view.worldZ(view.top.toDouble()) / step) * step).toInt()
            for (x in firstX..view.worldX(width.toDouble()).toInt() step step) {
                val u = view.x(x.toDouble()).roundToInt()
                g.fill(u, view.top, u + 1, view.bottom, 0x159dc2d8)
                if (u in max(x0, 34)..min(x1, width - 34)) {
                    g.fill(u, max(y0, view.top), u + 1, min(y1, view.bottom), 0x24f5fbff)
                    g.drawString(font, x.toString(), u + 3, max(y0, view.top) + 4, symbols.light, true)
                }
            }
            for (z in firstZ..view.worldZ(view.bottom.toDouble()).toInt() step step) {
                val v = view.y(z.toDouble()).roundToInt()
                g.fill(0, v, width, v + 1, 0x159dc2d8)
                if (v in max(y0, view.top + 15)..min(y1, view.bottom - 16)) {
                    g.fill(max(x0, 0), v, min(x1, width), v + 1, 0x24f5fbff)
                    g.drawString(font, z.toString(), max(frame.RAIL + 4, x0 + 3), v + 2, symbols.light, true)
                }
            }
        }
        val north = width - frame.RAIL - 14
        g.drawCenteredString(font, text("north"), north, HEADER + 7, symbols.light)
        for (i in 0..4) {
            g.fill(north - i, HEADER + 18 + i, north - i + 1, HEADER + 21 + i, symbols.light)
            g.fill(north + i, HEADER + 18 + i, north + i + 1, HEADER + 21 + i, symbols.accent)
        }
        if (texture == null && state.mapLoadStatus.isNotEmpty()) {
            g.drawString(font, font.plainSubstrByWidth(state.mapLoadStatus, width - 20), 8, view.bottom - 13, symbols.muted, true)
        }
    }

    private data class Point(val x: Int, val y: Int, val marker: CommonMapMarker, val alpha: Int)
    private data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        fun intersects(other: Rect) = x < other.x + other.w && x + w > other.x && y < other.y + other.h && y + h > other.y
    }

    private fun drawOverlays(g: GuiGraphics, mx: Int, my: Int): CommonMapMarker? {
        val occupied = mutableListOf<Rect>()
        val zone = state.zone()
        if (zone != null) {
            fun square(x: Double, z: Double, size: Double, trigger: Boolean) {
                if (size <= 0 || !size.isFinite() || !x.isFinite() || !z.isFinite()) return
                val side = max(1, (size * view.scale).roundToInt())
                val cx = view.x(x).roundToInt()
                val cy = view.y(z).roundToInt()
                symbols.square(g, cx - side / 2, cy - side / 2, side, trigger)
                if (trigger) {
                    symbols.flag(g, cx, cy)
                    occupied += Rect(cx - 7, cy - 8, 15, 16)
                }
            }
            square(zone.areaX, zone.areaZ, zone.areaSize, false)
            square(zone.triggerX, zone.triggerZ, zone.triggerSize, true)
        }
        val now = Util.getMillis()
        val player = Minecraft.getInstance().player
        val ownVehicleId = player?.mapVehicle()?.uuid
        fun ownVehicle(marker: CommonMapMarker) =
            marker.type == CommonMapMarkerType.VEHICLE && marker.id == ownVehicleId
        val points = state.markers.values.mapNotNull { marker ->
            if (marker.type !in state.visibleTypes || !inBounds(marker.x, marker.z)) return@mapNotNull null
            val alpha = marker.lifetime?.alpha(now) ?: 255
            if (alpha == 0) return@mapNotNull null
            val x = view.x(marker.x).roundToInt()
            val y = view.y(marker.z).roundToInt()
            if (x !in 0 until width || y !in view.top until view.bottom) return@mapNotNull null
            occupied += Rect(x - 8, y - 10, 16, 16)
            Point(x, y, marker, alpha)
        }.sortedBy {
            // A dismounting passenger can occupy the same map pixel as the vehicle.
            when {
                ownVehicle(it.marker) -> 0
                state.isOwnMarker(it.marker) -> 1
                it.marker.type == CommonMapMarkerType.WOUNDED -> 2
                it.marker.type == CommonMapMarkerType.VEHICLE -> 3
                else -> 4
            }
        }
        val hovered = points.minByOrNull { hypot((mx - it.x).toDouble(), (my - it.y).toDouble()) }
            ?.takeIf { hypot((mx - it.x).toDouble(), (my - it.y).toDouble()) <= 9 }
        for ((x, y, marker, alpha) in points.asReversed()) {
            symbols.marker(g, marker.type, x, y, ownVehicle(marker) || state.isOwnMarker(marker), marker.active, alpha, marker.side)
        }
        val showingOwnVehicle = ownVehicleId != null && points.any { ownVehicle(it.marker) }
        if (!showingOwnVehicle && player != null && inBounds(player.x, player.z)) {
            val px = view.x(player.x).roundToInt()
            val py = view.y(player.z).roundToInt()
            symbols.player(g, px, py, player.yRot)
            occupied += Rect(px - 10, py - 10, 20, 20)
        }
        drawLimitNotes(g, occupied)
        // Keep labels clear of the flag, other names and all unit symbols. Hover reveals a crowded name.
        for ((x, y, marker, alpha) in points) {
            val name = font.plainSubstrByWidth(marker.label, min(width / 3, 108))
            if (name.isBlank()) continue
            val w = font.width(name) + 6
            val box = listOf(
                Rect(x + 9, y - 6, w, 12), Rect(x - w - 9, y - 6, w, 12),
                Rect(x - w / 2, y - 24, w, 12), Rect(x - w / 2, y + 8, w, 12),
            ).firstOrNull { box ->
                box.x > frame.RAIL && box.x + w < width - frame.RAIL && box.y > view.top && box.y + box.h < view.bottom &&
                    occupied.none(box::intersects)
            } ?: continue
            occupied += box
            g.fill(box.x, box.y, box.x + w, box.y + box.h, symbols.fade(0xdf08121b.toInt(), alpha))
            val color = if (marker.type == CommonMapMarkerType.PLAYER_MARKER)
                symbols.pinColor(marker.side, state.isOwnMarker(marker)) else symbols.labelColor(marker.side)
            // Font.adjustColor interprets alpha values below 4 as opaque.
            if (alpha >= 4) g.drawString(font, name, box.x + 3, box.y + 2, symbols.fade(color, alpha), false)
        }
        return hovered?.marker
    }

    private fun inBounds(x: Double, z: Double) = x >= view.bounds.minX && x < view.bounds.maxX &&
        z >= view.bounds.minZ && z < view.bounds.maxZ

    private fun factionName(side: MapFaction?) = text("limits." + (side?.name?.lowercase() ?: "overview"))

    private fun drawLimitNotes(g: GuiGraphics, occupied: MutableList<Rect>) {
        for (note in limits.notes()) {
            val rect = note.extent
            val left = view.x(rect.left.toDouble()).roundToInt()
            val right = view.x(rect.right.toDouble()).roundToInt()
            val top = view.y(rect.top.toDouble()).roundToInt()
            val bottom = view.y(rect.bottom.toDouble()).roundToInt()
            if (right < frame.RAIL || left >= width - frame.RAIL || bottom < view.top || top >= view.bottom) continue
            val name = when {
                note.base != null -> text("limits.base." + note.base.name.lowercase())
                note.excluded.isEmpty() -> text("limits.all")
                else -> note.excluded.joinToString(text("limits.and")) { text("limits.ban." + it.name.lowercase()) }
                    .replaceFirstChar { it.uppercase() }
            }
            val label = if (note.base != null) name else "× $name"
            val w = font.width(label) + 10
            // At overview zoom a caption is often bigger than the entire base. Put it outside
            // the connected footprint, rather than covering the only visible part of the border.
            val outside = right - left < w + 10 || bottom - top < 32
            val x = if (outside) (left + right) / 2 else view.x((note.anchor.left + note.anchor.right) * .5).roundToInt()
            val y = view.y((note.anchor.top + note.anchor.bottom) * .5).roundToInt()
            val rows = if (outside) listOf(top - 20, bottom + 7, top - 36, bottom + 23)
                else listOf(y - 6, y - 23, y + 11, y - 39, y + 27)
            val box = rows.asSequence().map { Rect(x - w / 2, it, w, 13) }
                .firstOrNull { it.x > frame.RAIL && it.x + w < width - frame.RAIL &&
                    it.y > view.top && it.y + it.h < view.bottom && occupied.none(it::intersects) } ?: continue
            occupied += box
            if (outside && box.y + box.h == top - 7) g.fill(x, top - 7, x + 1, top - 2, note.color)
            if (outside && box.y == bottom + 7) g.fill(x, bottom + 2, x + 1, bottom + 7, note.color)
            g.fill(box.x, box.y, box.x + w, box.y + 13, 0xee111b26.toInt())
            g.fill(box.x, box.y, box.x + 2, box.y + 13, note.color)
            g.drawString(font, label, box.x + 6, box.y + 3, symbols.light, false)
        }
    }

    private fun drawHeader(g: GuiGraphics, mx: Int, my: Int) {
        frame.brand(g)
        val heading = when {
            width < 420 -> text("short")
            state.observing -> text("observer")
            else -> title.string
        }
        g.drawString(font, font.plainSubstrByWidth(heading, layerButtonX - 32),
            27, 8, frame.ink, false)
        fun button(x: Int, w: Int, active: Boolean = false): Int {
            val over = mx in x until x + w && my in 3 until HEADER - 3
            frame.key(g, x, 3, w, HEADER - 6, over, active)
            return if (active || over) frame.accent else frame.light
        }
        val layerTint = button(layerButtonX, 52, layersOpen)
        frame.layers(g, layerButtonX + 5, 7, layerTint)
        g.drawCenteredString(font, text("layers"), layerButtonX + 32, 8, layerTint)
        if (limits.selectable) {
            val tint = button(selectX, selectWidth, selectorOpen)
            val name = factionName(limits.selection)
            val full = text("limits") + " · " + name
            val value = if (font.width(full) <= selectWidth - 19) full else name
            g.drawString(font, font.plainSubstrByWidth(value, selectWidth - 17), selectX + 5, 8, tint, true)
            val x = selectX + selectWidth - 8
            for (i in 0..2) g.fill(x - 2 + i, 10 + i, x + 3 - i, 11 + i, tint)
        }
        val minus = button(zoomX, 18)
        g.fill(zoomX + 5, 10, zoomX + 13, 12, minus)
        val zoomTint = button(zoomX + 19, 38)
        g.drawCenteredString(font, String.format(Locale.ROOT, "%.1fx", view.zoom), zoomX + 38, 8, zoomTint)
        val plus = button(zoomX + 58, 18)
        g.fill(zoomX + 63, 10, zoomX + 71, 12, plus)
        g.fill(zoomX + 66, 7, zoomX + 68, 15, plus)
        val closeTint = button(width - 23, 18)
        for (i in -3..3) {
            g.fill(width - 15 + i, 11 + i, width - 13 + i, 12 + i, closeTint)
            g.fill(width - 15 - i, 11 + i, width - 13 - i, 12 + i, closeTint)
        }
        val coords = if (overMap(pointerX.toDouble(), pointerY.toDouble()) && !overPanel(pointerX.toDouble(), pointerY.toDouble())) {
            position(view.worldX(pointerX.toDouble()), view.worldZ(pointerY.toDouble()))
        } else Minecraft.getInstance().player?.let { position(it.x, it.z) } ?: ""
        val start = zoomX - 10 - font.width(coords)
        if (start > selectX + (if (limits.selectable) selectWidth else 0) + 4) {
            g.drawString(font, coords, start, 8, frame.ink, false)
        }
    }

    private fun drawFooter(g: GuiGraphics) {
        val y = view.bottom
        var x = 7
        if (Util.getMillis() < noticeUntil) {
            g.drawString(font, font.plainSubstrByWidth(notice, width - 14), x, y + 7, frame.warning, false)
            return
        }
        // Keep a readable metric scale even at the largest GUI setting. Shorten it before dropping hints.
        val step = if (width < 420) view.gridStep(16.0) else view.gridStep()
        val pixels = (step * view.scale).roundToInt()
        val label = text("meters", step)
        val start = width - 9 - pixels
        val labelX = start - 7 - font.width(label)
        val showScale = labelX >= width / 2
        val hintEnd = if (showScale) labelX - 7 else width - 7
        fun hint(key: String, action: String) {
            val keyWidth = font.width(key) + 8
            val w = keyWidth + font.width(action) + 4
            if (x + w > hintEnd) return
            frame.key(g, x, y + 4, keyWidth, 14)
            g.drawString(font, key, x + 4, y + 7, frame.light, true)
            g.drawString(font, action, x + keyWidth + 4, y + 7, frame.secondary, false)
            x += w + if (width >= 440) 16 else 7
        }
        if (teleportEnabled && !riding) hint("2× " + text("left"), text("teleport"))
        if (state.allowMarkers) {
            hint(text("right"), text("place"))
            hint(text("left"), text("remove"))
        }
        hint(text("drag"), text("move"))
        hint(text("wheel"), text("zoom"))
        hint("Esc", text("close"))
        if (showScale) {
            g.drawString(font, label, labelX, y + 7, frame.ink, false)
            g.fill(start, y + 12, width - 8, y + 13, frame.ink)
            for (p in listOf(start, start + pixels / 2, start + pixels)) {
                g.fill(p, y + 7, p + 1, y + 12, frame.ink)
            }
        }
    }

    private fun drawSelector(g: GuiGraphics, mx: Int, my: Int) {
        g.pose().pushPose()
        g.pose().translate((selectX - 8).toFloat(), 0f, 0f)
        frame.menu(g, selectWidth, HEADER, selectBottom)
        g.pose().popPose()
        for ((i, side) in limits.choices.withIndex()) {
            val y = HEADER + 4 + i * ROW
            if (mx in selectX until selectX + selectWidth && my in y until y + ROW || limits.selection == side)
                g.fill(selectX + 3, y, selectX + selectWidth - 3, y + ROW, frame.hover)
            g.fill(selectX + 6, y + 5, selectX + 9, y + 13, side?.let(BoundaryContours::color) ?: frame.ink)
            g.drawString(font, factionName(side), selectX + 14, y + 5, frame.ink, false)
        }
    }

    private fun drawLayers(g: GuiGraphics, mx: Int, my: Int) {
        frame.menu(g, panelWidth, HEADER, panelBottom)
        repeat(visibleRows) { index ->
            val y = HEADER + 4 + index * ROW
            val row = index + panelScroll
            val type = layers.getOrNull(row)
            val enabled = when {
                type != null -> type in state.visibleTypes
                row > layers.size -> limits.visible
                else -> grid
            }
            val over = mx in 11 until panelWidth + 5 && my in y until y + ROW
            if (over) {
                g.fill(11, y, panelWidth + 5, y + ROW, frame.hover)
            }
            frame.slot(g, 14, y, 18, 18)
            if (type != null) {
                symbols.marker(g, type, 23, y + if (type == CommonMapMarkerType.PLAYER_MARKER) 14 else 9, false, enabled)
            } else if (row > layers.size) {
                g.fill(17, y + 6, 29, y + 8, BoundaryContours.RED)
                for (i in 0..3) for (j in 0..2)
                    g.fill(20 + j * 4 - i, y + 8 + i, 21 + j * 4 - i, y + 9 + i, symbols.fade(BoundaryContours.RED, 245 - i * 52))
            } else {
                for (offset in listOf(0, 4, 8)) {
                    g.fill(19 + offset, y + 5, 20 + offset, y + 14, frame.light)
                    g.fill(19, y + 5 + offset, 28, y + 6 + offset, frame.light)
                }
            }
            val label = when {
                row > layers.size -> text("limits")
                type == null -> text("grid")
                type == CommonMapMarkerType.TEAMMATE && state.observing -> text("players")
                type == CommonMapMarkerType.PLAYER_MARKER && !state.syncTeamMarkers -> text("personal")
                else -> text(type.name.lowercase())
            }
            g.drawString(font, font.plainSubstrByWidth(label, panelWidth - 50), 37, y + 5,
                if (enabled) frame.ink else 0xff686868.toInt(), false)
            frame.checkbox(g, panelWidth - 13, y + 2, enabled, over)
        }
    }

    private fun overPanel(x: Double, y: Double) =
        layersOpen && x >= 8 && x < 8 + panelWidth && y >= HEADER && y < panelBottom ||
            selectorOpen && x >= selectX && x < selectX + selectWidth && y >= HEADER && y < selectBottom

    private fun overMap(x: Double, y: Double): Boolean {
        if (!view.inside(x, y)) return false
        return x >= frame.RAIL && x < width - frame.RAIL
    }

    override fun mouseClicked(mx: Double, my: Double, button: Int): Boolean {
        val key = CommonMapClient.key
        if (key.matchesMouse(button) && key.keyModifier.isActive(key.keyConflictContext)) {
            CommonMapClient.input(GLFW.GLFW_PRESS)
            return true
        }
        // A point on tilted glass is not the corresponding world coordinate yet.
        if (!isMapInteractive) return true
        press = null
        if (button != 0 || overPanel(mx, my) || !overMap(mx, my)) clicks.cancel()
        if (my < HEADER) {
            if (button == 0 && my >= 3 && my < HEADER - 3) {
                when (mx.toInt()) {
                    in layerButtonX until layerButtonX + 52 -> {
                        selectorOpen = false
                        layersOpen = !layersOpen
                    }
                    in selectX until selectX + selectWidth -> if (limits.selectable) {
                        layersOpen = false
                        selectorOpen = !selectorOpen
                    }
                    in zoomX until zoomX + 18 -> view.zoomBy(1 / 1.4)
                    in zoomX + 19 until zoomX + 57 -> view.reset()
                    in zoomX + 58 until zoomX + 76 -> view.zoomBy(1.4)
                    in width - 23 until width - 5 -> onClose()
                }
            }
            return true
        }
        if (selectorOpen) {
            clicks.cancel()
            if (button == 0 && overPanel(mx, my) && my >= HEADER + 4 && my < selectBottom - 4) {
                limits.select(limits.choices[((my - HEADER - 4) / ROW).toInt()])
            }
            selectorOpen = false
            return true
        }
        if (overPanel(mx, my)) {
            if (button == 0 && my >= HEADER + 4 && my < panelBottom - 4) {
                val index = panelScroll + ((my - HEADER - 4) / ROW).toInt()
                val type = layers.getOrNull(index)
                when {
                    index > layers.size -> limits.visible = !limits.visible
                    type == null -> grid = !grid
                    else -> state.toggleType(type)
                }
            }
            return true
        }
        if (!overMap(mx, my)) return false
        if (button == 1 && state.allowMarkers) {
            state.visibleTypes.add(CommonMapMarkerType.PLAYER_MARKER)
            CommonMapNetwork.setPlayerMarker(state.mapId, view.worldX(mx), view.worldZ(my))
        } else if (button == 0) {
            press = mx to my
            dragging = false
        }
        return true
    }

    override fun mouseDragged(mx: Double, my: Double, button: Int, dx: Double, dy: Double): Boolean {
        val down = press ?: return false
        if (button != 0) return false
        if (dragging) view.pan(dx, dy)
        else if (hypot(mx - down.first, my - down.second) > DRAG_THRESHOLD) {
            clicks.cancel()
            dragging = true
            view.pan(mx - down.first, my - down.second)
        }
        return true
    }

    override fun mouseReleased(mx: Double, my: Double, button: Int): Boolean {
        if (CommonMapClient.key.matchesMouse(button)) {
            CommonMapClient.input(GLFW.GLFW_RELEASE)
            return true
        }
        val down = press ?: return false
        if (button != 0) return false
        press = null
        if (!dragging && !overPanel(mx, my) && overMap(mx, my) &&
            hypot(mx - down.first, my - down.second) <= DRAG_THRESHOLD) {
            when (clicks.click(mx, my, Util.getMillis(), teleportEnabled)) {
                MapClickGesture.Action.NONE -> Unit
                MapClickGesture.Action.REMOVE_MARKER -> removeMarker()
                MapClickGesture.Action.TELEPORT -> {
                    if (riding) {
                        showNotice("teleport_dismount")
                        return true
                    }
                    showNotice("teleport_loading")
                    PacketDistributor.sendToServer(MapTeleportRequest(teleportSession,
                        floor(view.worldX(mx)).toInt(), floor(view.worldZ(my)).toInt()))
                }
            }
        } else clicks.cancel()
        dragging = false
        return true
    }

    override fun mouseScrolled(mx: Double, my: Double, dx: Double, dy: Double): Boolean {
        if (!isMapInteractive) return true
        clicks.cancel()
        press = null
        if (overPanel(mx, my)) {
            if (selectorOpen) return true
            panelScroll = (panelScroll - dy.sign.toInt()).coerceIn(0, rows - visibleRows)
        } else if (overMap(mx, my)) {
            view.zoomBy(1.2.pow(dy.coerceIn(-4.0, 4.0)), mx, my)
        }
        return true
    }

    private fun position(x: Double, z: Double) = "X " + floor(x).toInt() + "   Z " + floor(z).toInt()
    private fun text(key: String, vararg args: Any) = Component.translatable("svocraft.map." + key, *args).string

    companion object {
        private const val HEADER = 24
        private const val FOOTER = 21
        private const val ROW = 18
        private const val DRAG_THRESHOLD = 3.0
    }
}
