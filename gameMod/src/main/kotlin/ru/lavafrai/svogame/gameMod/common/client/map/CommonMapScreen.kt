package ru.lavafrai.svogame.gameMod.common.client.map

import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarker
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerType
import ru.lavafrai.svogame.gameMod.common.map.network.CommonMapNetwork
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class CommonMapScreen : Screen(Component.literal("Tactical Map")) {
    private var panelLeft = 12
    private var panelTop = 32
    private var panelWidth = 210
    private var panelBottom = 0
    private var mapLeft = 0
    private var mapTop = 32
    private var mapRight = 0
    private var mapBottom = 0
    private var zoom = 0.55
    private var panX = 480.0
    private var panY = 540.0
    private var panelScroll = 0.0
    private var draggingMap = false
    private var pendingMapClick = false
    private var mapClickX = 0.0
    private var mapClickY = 0.0
    private var mapClickMarker: CommonMapMarker? = null
    private var hoveredMarker: CommonMapMarker? = null

    override fun init() {
        super.init()
        layout()
        zoom = zoom.coerceIn(minZoom(), MAX_ZOOM)
        clampPan()
        clampPanelScroll()
    }

    override fun isPauseScreen(): Boolean = false

    override fun render(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        layout()
        renderBackground(guiGraphics)
        guiGraphics.fill(0, 0, width, height, 0x99000000.toInt())
        guiGraphics.drawCenteredString(font, title, width / 2, 12, 0xFFE0E0E0.toInt())
        renderPanel(guiGraphics, mouseX, mouseY)
        renderMap(guiGraphics, mouseX, mouseY)
        hoveredMarker?.let { guiGraphics.renderComponentTooltip(font, markerTooltip(it), mouseX, mouseY) }
        super.render(guiGraphics, mouseX, mouseY, partialTick)
    }

    override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (button == 0 && isInsideMap(mouseX, mouseY)) {
            pendingMapClick = true
            draggingMap = false
            mapClickX = mouseX
            mapClickY = mouseY
            mapClickMarker = markerAt(mouseX, mouseY)
            return true
        }
        if (button == 0 && isInsidePanel(mouseX, mouseY)) {
            legendTypeAt(mouseY)?.let {
                CommonMapClientState.toggleType(it)
                return true
            }
        }
        return super.mouseClicked(mouseX, mouseY, button)
    }

    override fun mouseReleased(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (button == 0 && pendingMapClick) {
            if (!draggingMap) handleMapLeftClick(mapClickX, mapClickY, mapClickMarker)
            pendingMapClick = false
            draggingMap = false
            mapClickMarker = null
            return true
        }
        return super.mouseReleased(mouseX, mouseY, button)
    }

    override fun mouseDragged(mouseX: Double, mouseY: Double, button: Int, dragX: Double, dragY: Double): Boolean {
        if (button == 0 && pendingMapClick) {
            if (!draggingMap && (abs(mouseX - mapClickX) > DRAG_THRESHOLD || abs(mouseY - mapClickY) > DRAG_THRESHOLD)) {
                draggingMap = true
            }
            if (!draggingMap) return true
            panX -= dragX / zoom
            panY -= dragY / zoom
            clampPan()
            return true
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, delta: Double): Boolean {
        if (isInsidePanel(mouseX, mouseY)) {
            panelScroll -= delta * 18.0
            clampPanelScroll()
            return true
        }
        if (isInsideMap(mouseX, mouseY)) {
            val beforeX = panX + (mouseX - mapLeft) / zoom
            val beforeY = panY + (mouseY - mapTop) / zoom
            val factor = if (delta > 0.0) 1.12 else 1.0 / 1.12
            zoom = (zoom * factor).coerceIn(minZoom(), MAX_ZOOM)
            panX = beforeX - (mouseX - mapLeft) / zoom
            panY = beforeY - (mouseY - mapTop) / zoom
            clampPan()
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, delta)
    }

    private fun layout() {
        panelBottom = height - 12
        panelWidth = min(220, max(180, width / 4))
        mapLeft = panelLeft + panelWidth + 8
        mapTop = panelTop
        mapRight = width - 12
        mapBottom = height - 12
    }

    private fun renderPanel(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int) {
        drawVanillaPanel(guiGraphics, panelLeft, panelTop, panelLeft + panelWidth, panelBottom)
        guiGraphics.enableScissor(panelLeft + 2, panelTop + 2, panelLeft + panelWidth - 2, panelBottom - 2)
        val contentX = panelLeft + 12
        var y = (panelTop + 12 - panelScroll).roundToInt()
        guiGraphics.drawString(font, "LEGEND", contentX, y, 0xFFE0E0E0.toInt(), false)
        y += 16
        for (type in CommonMapMarkerType.values()) {
            renderLegendRow(guiGraphics, type, contentX, y, mouseX, mouseY)
            y += LEGEND_ROW_HEIGHT
        }
        y += 10
        guiGraphics.drawString(font, "CONTROLS", contentX, y, 0xFFE0E0E0.toInt(), false)
        y += 16
        listOf("LMB - marker", "LMB + drag - move", "Wheel - zoom", "Esc - close").forEach { line ->
            guiGraphics.drawString(font, line, contentX, y, 0xFFB0B0B0.toInt(), false)
            y += 12
        }
        y += 6
        guiGraphics.drawString(font, "MAP", contentX, y, 0xFFE0E0E0.toInt(), false)
        y += 14
        wrapStatus(CommonMapClientState.mapLoadStatus).forEach { line ->
            guiGraphics.drawString(font, line, contentX, y, 0xFF8FAF8F.toInt(), false)
            y += 10
        }
        guiGraphics.disableScissor()
    }

    private fun renderLegendRow(guiGraphics: GuiGraphics, type: CommonMapMarkerType, x: Int, y: Int, mouseX: Int, mouseY: Int) {
        val enabled = type in CommonMapClientState.visibleTypes
        val rowLeft = x - 4
        val rowRight = panelLeft + panelWidth - 10
        val hovered = mouseX in rowLeft..rowRight && mouseY in y..(y + LEGEND_ROW_HEIGHT - 2)
        val background = when {
            hovered && enabled -> 0x66303030
            hovered -> 0x44222222
            enabled -> 0x33181818
            else -> 0x22101010
        }
        guiGraphics.fill(rowLeft, y - 2, rowRight, y + LEGEND_ROW_HEIGHT - 3, background)
        drawMarkerIcon(guiGraphics, type, x + 7, y + 5, if (enabled) markerColor(type) else 0xFF5A5A5A.toInt())
        guiGraphics.drawString(font, if (enabled) "[x]" else "[ ]", x + 18, y + 1, if (enabled) 0xFF88FF88.toInt() else 0xFF777777.toInt(), false)
        guiGraphics.drawString(font, type.displayName, x + 42, y + 1, if (enabled) 0xFFE6E6E6.toInt() else 0xFF777777.toInt(), false)
    }

    private fun renderMap(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int) {
        drawVanillaPanel(guiGraphics, mapLeft, mapTop, mapRight, mapBottom)
        guiGraphics.enableScissor(mapLeft + 2, mapTop + 2, mapRight - 2, mapBottom - 2)
        when {
            CommonMapClientState.mapTexture != null -> renderMapTexture(guiGraphics, CommonMapClientState.mapTexture!!)
            hasStaticMapTexture() -> renderMapTexture(guiGraphics, STATIC_MAP_TEXTURE)
            else -> renderPlaceholderBase(guiGraphics)
        }
        renderCoordinateGrid(guiGraphics)
        hoveredMarker = renderMarkers(guiGraphics, mouseX, mouseY)
        guiGraphics.disableScissor()
    }

    private fun renderMapTexture(guiGraphics: GuiGraphics, texture: ResourceLocation) {
        val bounds = CommonMapClientState.bounds
        RenderSystem.setShaderTexture(0, texture)
        guiGraphics.pose().pushPose()
        guiGraphics.pose().translate(mapLeft - panX * zoom, mapTop - panY * zoom, 0.0)
        guiGraphics.pose().scale(zoom.toFloat(), zoom.toFloat(), 1.0f)
        guiGraphics.blit(texture, 0, 0, 0.0f, 0.0f, bounds.imageWidth, bounds.imageHeight, bounds.imageWidth, bounds.imageHeight)
        guiGraphics.pose().popPose()
    }

    private fun renderPlaceholderBase(guiGraphics: GuiGraphics) {
        val bounds = CommonMapClientState.bounds
        guiGraphics.fill(mapLeft + 2, mapTop + 2, mapRight - 2, mapBottom - 2, 0xFF050505.toInt())
        guiGraphics.fill(
            worldToScreenX(bounds.minX.toDouble()).roundToInt(),
            worldToScreenY(bounds.minZ.toDouble()).roundToInt(),
            worldToScreenX(bounds.maxX.toDouble()).roundToInt(),
            worldToScreenY(bounds.maxZ.toDouble()).roundToInt(),
            0xFF111811.toInt(),
        )
    }

    private fun renderCoordinateGrid(guiGraphics: GuiGraphics) {
        val bounds = CommonMapClientState.bounds
        val step = gridStep()
        var x = (bounds.minX / step) * step
        while (x <= bounds.maxX) {
            val sx = worldToScreenX(x.toDouble()).roundToInt()
            guiGraphics.vLine(sx, mapTop + 2, mapBottom - 2, if (x == 0) 0xAA779977.toInt() else 0x44556655)
            if (sx in mapLeft..mapRight) guiGraphics.drawString(font, x.toString(), sx + 3, mapTop + 6, 0xFF7E997E.toInt(), false)
            x += step
        }
        var z = (bounds.minZ / step) * step
        while (z <= bounds.maxZ) {
            val sy = worldToScreenY(z.toDouble()).roundToInt()
            guiGraphics.hLine(mapLeft + 2, mapRight - 2, sy, if (z == 0) 0xAA779977.toInt() else 0x44556655)
            if (sy in mapTop..mapBottom) guiGraphics.drawString(font, z.toString(), mapLeft + 6, sy + 3, 0xFF7E997E.toInt(), false)
            z += step
        }
    }

    private fun renderMarkers(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int): CommonMapMarker? {
        var hovered: CommonMapMarker? = null
        val bounds = CommonMapClientState.bounds
        for (marker in CommonMapClientState.markers.values) {
            if (marker.type !in CommonMapClientState.visibleTypes) continue
            val worldX = marker.x.coerceIn(bounds.minX.toDouble(), bounds.maxX.toDouble())
            val worldZ = marker.z.coerceIn(bounds.minZ.toDouble(), bounds.maxZ.toDouble())
            val sx = worldToScreenX(worldX)
            val sy = worldToScreenY(worldZ)
            if (sx !in mapLeft.toDouble()..mapRight.toDouble() || sy !in mapTop.toDouble()..mapBottom.toDouble()) continue
            val ix = sx.roundToInt()
            val iy = sy.roundToInt()
            val color = if (marker.active) markerColor(marker) else 0xFF777777.toInt()
            drawMarkerIcon(guiGraphics, marker.type, ix, iy, color)
            if (zoom >= 0.5) guiGraphics.drawString(font, markerLabel(marker), ix + 8, iy - 4, if (marker.active) 0xFFE8E8E8.toInt() else 0xFF999999.toInt(), true)
            val distance = sqrt((mouseX - sx) * (mouseX - sx) + (mouseY - sy) * (mouseY - sy))
            if (distance <= 8.0) hovered = marker
        }
        return hovered
    }

    private fun drawMarkerIcon(guiGraphics: GuiGraphics, type: CommonMapMarkerType, cx: Int, cy: Int, color: Int) {
        when (type) {
            CommonMapMarkerType.EVACUATION -> {
                guiGraphics.hLine(cx - 5, cx + 5, cy + 4, color)
                guiGraphics.hLine(cx - 3, cx + 3, cy + 2, color)
                guiGraphics.hLine(cx - 1, cx + 1, cy, color)
                guiGraphics.fill(cx - 2, cy + 4, cx + 3, cy + 8, color)
            }
            CommonMapMarkerType.POINT_OF_INTEREST -> {
                guiGraphics.hLine(cx - 1, cx + 1, cy - 5, color)
                guiGraphics.hLine(cx - 3, cx + 3, cy - 3, color)
                guiGraphics.hLine(cx - 5, cx + 5, cy, color)
                guiGraphics.hLine(cx - 3, cx + 3, cy + 3, color)
                guiGraphics.hLine(cx - 1, cx + 1, cy + 5, color)
            }
            CommonMapMarkerType.CONTAINER -> guiGraphics.fill(cx - 5, cy - 5, cx + 6, cy + 6, color)
            CommonMapMarkerType.SQUAD -> {
                guiGraphics.fill(cx - 5, cy - 4, cx + 5, cy + 5, color)
                guiGraphics.fill(cx - 2, cy - 7, cx + 3, cy - 3, color)
            }
            CommonMapMarkerType.ENEMY_ACTIVITY -> {
                guiGraphics.hLine(cx - 5, cx + 5, cy - 5, color)
                guiGraphics.hLine(cx - 3, cx + 3, cy - 3, color)
                guiGraphics.hLine(cx - 1, cx + 1, cy - 1, color)
                guiGraphics.hLine(cx - 3, cx + 3, cy + 2, color)
                guiGraphics.hLine(cx - 5, cx + 5, cy + 5, color)
            }
            CommonMapMarkerType.PLAYER_MARKER -> {
                guiGraphics.vLine(cx, cy - 6, cy + 6, color)
                guiGraphics.hLine(cx - 6, cx + 6, cy, color)
                guiGraphics.fill(cx - 2, cy - 2, cx + 3, cy + 3, color)
            }
        }
        guiGraphics.fill(cx - 1, cy - 1, cx + 2, cy + 2, 0xAA000000.toInt())
    }

    private fun drawVanillaPanel(guiGraphics: GuiGraphics, left: Int, top: Int, right: Int, bottom: Int) {
        guiGraphics.fill(left, top, right, bottom, 0xCC101010.toInt())
        guiGraphics.hLine(left, right - 1, top, 0xFF6F6F6F.toInt())
        guiGraphics.hLine(left, right - 1, bottom - 1, 0xFF050505.toInt())
        guiGraphics.vLine(left, top, bottom - 1, 0xFF6F6F6F.toInt())
        guiGraphics.vLine(right - 1, top, bottom - 1, 0xFF050505.toInt())
        guiGraphics.fill(left + 1, top + 1, right - 1, bottom - 1, 0xAA1B1B1B.toInt())
    }

    private fun legendTypeAt(mouseY: Double): CommonMapMarkerType? {
        val contentY = mouseY + panelScroll - panelTop - 28
        if (contentY < 0) return null
        return CommonMapMarkerType.values().getOrNull((contentY / LEGEND_ROW_HEIGHT).toInt())
    }

    private fun markerTooltip(marker: CommonMapMarker): List<Component> {
        val lines = mutableListOf<Component>()
        if (marker.type == CommonMapMarkerType.PLAYER_MARKER) {
            lines += Component.literal(if (CommonMapClientState.isOwnMarker(marker)) "Моя метка" else "Метка: ${marker.label}")
        } else {
            lines += Component.literal(marker.label)
            lines += Component.literal("Type: ${marker.type.displayName}")
        }
        lines += Component.literal("Coordinates: ${marker.x.roundToInt()}, ${marker.z.roundToInt()}")
        val player = Minecraft.getInstance().player
        if (player != null) {
            val dx = player.x - marker.x
            val dz = player.z - marker.z
            lines += Component.literal("Distance: ${String.format(Locale.ROOT, "%.0f", sqrt(dx * dx + dz * dz))} blocks")
        }
        return lines
    }

    private fun handleMapLeftClick(mouseX: Double, mouseY: Double, marker: CommonMapMarker?) {
        if (marker != null) {
            if (CommonMapClientState.isOwnMarker(marker)) {
                CommonMapNetwork.removePlayerMarker(CommonMapClientState.mapId)
            }
            return
        }
        val world = screenToWorld(mouseX, mouseY)
        CommonMapNetwork.setPlayerMarker(CommonMapClientState.mapId, world.first, world.second)
    }

    private fun markerAt(mouseX: Double, mouseY: Double): CommonMapMarker? {
        val bounds = CommonMapClientState.bounds
        var result: CommonMapMarker? = null
        var bestDistance = Double.MAX_VALUE
        for (marker in CommonMapClientState.markers.values) {
            if (marker.type !in CommonMapClientState.visibleTypes) continue
            val worldX = marker.x.coerceIn(bounds.minX.toDouble(), bounds.maxX.toDouble())
            val worldZ = marker.z.coerceIn(bounds.minZ.toDouble(), bounds.maxZ.toDouble())
            val sx = worldToScreenX(worldX)
            val sy = worldToScreenY(worldZ)
            if (sx !in mapLeft.toDouble()..mapRight.toDouble() || sy !in mapTop.toDouble()..mapBottom.toDouble()) continue
            val distance = sqrt((mouseX - sx) * (mouseX - sx) + (mouseY - sy) * (mouseY - sy))
            if (distance <= 8.0 && distance < bestDistance) {
                result = marker
                bestDistance = distance
            }
        }
        return result
    }

    private fun markerLabel(marker: CommonMapMarker): String =
        if (marker.type == CommonMapMarkerType.PLAYER_MARKER && CommonMapClientState.isOwnMarker(marker)) {
            "Моя метка"
        } else {
            marker.label
        }

    private fun worldToScreenX(worldX: Double): Double {
        val bounds = CommonMapClientState.bounds
        val u = (worldX - bounds.minX).toDouble() / (bounds.maxX - bounds.minX).toDouble()
        return mapLeft + (u * bounds.imageWidth - panX) * zoom
    }

    private fun worldToScreenY(worldZ: Double): Double {
        val bounds = CommonMapClientState.bounds
        val v = (worldZ - bounds.minZ).toDouble() / (bounds.maxZ - bounds.minZ).toDouble()
        return mapTop + (v * bounds.imageHeight - panY) * zoom
    }

    private fun screenToWorld(mouseX: Double, mouseY: Double): Pair<Double, Double> {
        val bounds = CommonMapClientState.bounds
        val pixelX = panX + (mouseX - mapLeft) / zoom
        val pixelY = panY + (mouseY - mapTop) / zoom
        val worldX = bounds.minX + (pixelX / bounds.imageWidth) * (bounds.maxX - bounds.minX)
        val worldZ = bounds.minZ + (pixelY / bounds.imageHeight) * (bounds.maxZ - bounds.minZ)
        return worldX.coerceIn(bounds.minX.toDouble(), bounds.maxX.toDouble()) to worldZ.coerceIn(bounds.minZ.toDouble(), bounds.maxZ.toDouble())
    }

    private fun clampPan() {
        val bounds = CommonMapClientState.bounds
        val visibleWidth = mapViewportWidth() / zoom
        val visibleHeight = mapViewportHeight() / zoom
        panX = panX.coerceIn(0.0, max(0.0, bounds.imageWidth - visibleWidth))
        panY = panY.coerceIn(0.0, max(0.0, bounds.imageHeight - visibleHeight))
    }

    private fun clampPanelScroll() {
        val maxScroll = max(0, panelContentHeight() - (panelBottom - panelTop - 20))
        panelScroll = panelScroll.coerceIn(0.0, maxScroll.toDouble())
    }

    private fun minZoom(): Double {
        val bounds = CommonMapClientState.bounds
        val fitWidth = mapViewportWidth().toDouble() / bounds.imageWidth.toDouble()
        val fitHeight = mapViewportHeight().toDouble() / bounds.imageHeight.toDouble()
        return max(MIN_ZOOM, max(fitWidth, fitHeight))
    }

    private fun gridStep(): Int {
        val span = max(CommonMapClientState.bounds.maxX - CommonMapClientState.bounds.minX, CommonMapClientState.bounds.maxZ - CommonMapClientState.bounds.minZ)
        return when {
            span <= 500 -> 50
            span <= 1500 -> 100
            span <= 3000 -> 250
            else -> 500
        }
    }

    private fun wrapStatus(status: String): List<String> = status.chunked(26).take(3)
    private fun mapViewportWidth(): Int = max(1, mapRight - mapLeft - 4)
    private fun mapViewportHeight(): Int = max(1, mapBottom - mapTop - 4)
    private fun panelContentHeight(): Int = 12 + 16 + CommonMapMarkerType.values().size * LEGEND_ROW_HEIGHT + 10 + 16 + 82
    private fun isInsidePanel(mouseX: Double, mouseY: Double): Boolean = mouseX >= panelLeft && mouseX <= panelLeft + panelWidth && mouseY >= panelTop && mouseY <= panelBottom
    private fun isInsideMap(mouseX: Double, mouseY: Double): Boolean = mouseX >= mapLeft && mouseX <= mapRight && mouseY >= mapTop && mouseY <= mapBottom
    private fun hasStaticMapTexture(): Boolean = Minecraft.getInstance().resourceManager.getResource(STATIC_MAP_TEXTURE).isPresent

    private fun markerColor(marker: CommonMapMarker): Int =
        if (marker.type == CommonMapMarkerType.PLAYER_MARKER && !CommonMapClientState.isOwnMarker(marker)) {
            0xFF66CCFF.toInt()
        } else {
            markerColor(marker.type)
        }

    private fun markerColor(type: CommonMapMarkerType): Int = when (type) {
        CommonMapMarkerType.EVACUATION -> 0xFF55DD55.toInt()
        CommonMapMarkerType.POINT_OF_INTEREST -> 0xFFD070FF.toInt()
        CommonMapMarkerType.CONTAINER -> 0xFF509BFF.toInt()
        CommonMapMarkerType.SQUAD -> 0xFFFFFF66.toInt()
        CommonMapMarkerType.ENEMY_ACTIVITY -> 0xFFFF6060.toInt()
        CommonMapMarkerType.PLAYER_MARKER -> 0xFFFFFFFF.toInt()
    }

    companion object {
        private val STATIC_MAP_TEXTURE: ResourceLocation = ResourceLocation.fromNamespaceAndPath(SvoGameIds.MOD_ID, "textures/gui/event_map/map.png")
        private const val LEGEND_ROW_HEIGHT = 18
        private const val MIN_ZOOM = 0.25
        private const val MAX_ZOOM = 3.0
        private const val DRAG_THRESHOLD = 3.0
    }
}
