package ru.lavafrai.svogame.gameMod.common.client.map

import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarker
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerType
import ru.lavafrai.svogame.gameMod.common.map.EventMapBounds
import ru.lavafrai.svogame.gameMod.common.map.MapPinLifetime
import ru.lavafrai.svogame.gameMod.common.map.network.MapDefinitionS2CPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkerDto
import ru.lavafrai.svogame.gameMod.common.map.network.MapLimitsPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkersS2CPacket
import ru.lavafrai.svogame.gameMod.shared.api.MapZone
import java.util.UUID
import kotlin.math.hypot

object CommonMapClientState {
    // Keep only the geometry of the last map in this client world, never a screen or its input state.
    // The advertised identity survives GPU texture eviction and asynchronous cache reads.
    internal val viewport = MapViewport()
    internal val boundaries = BoundaryLayer()
    val mapLimits get() = boundaries.rules
    val limitSelection get() = boundaries.selection
    val limitsVisible get() = boundaries.visible
    private var definition: MapDefinitionS2CPacket? = null

    var bounds: EventMapBounds = EventMapBounds.fallback()
    var mapId: String = "event"
    var mapMode: String = "tactical"
    var mapImageHash: String? = null
    var mapTexture: ResourceLocation? = null
    var mapLoadStatus: String = ""
    var showTeammates = false
        private set
    var allowMarkers = false
        private set
    var syncTeamMarkers = false
        private set
    var observing = false
        private set

    // A player's position and their pin may carry the same UUID.
    var markers = linkedMapOf<Pair<CommonMapMarkerType, UUID>, CommonMapMarker>()
        private set
    val visibleTypes = CommonMapMarkerType.entries.toMutableSet()
    private var target: MapZone? = null
    private var origin: MapZone? = null
    private var receivedAt = 0L

    fun reset() {
        CommonMapImageClient.reset()
        definition = null
        viewport.reset()
        clearOverlays()
        boundaries.visible = true
        visibleTypes.addAll(CommonMapMarkerType.entries)
        bounds = EventMapBounds.fallback()
        mapId = "event"
        mapMode = "tactical"
        mapLoadStatus = ""
    }

    private fun clearOverlays() {
        boundaries.update(null)
        showTeammates = false
        allowMarkers = false
        syncTeamMarkers = false
        observing = false
        markers.clear()
        target = null
        origin = null
    }

    fun applyDefinition(packet: MapDefinitionS2CPacket) {
        if (!packet.bounds.valid()) return
        if (definition != packet) {
            definition = packet
            viewport.reset()
        }
        val changed = packet.mapId != mapId || bounds != packet.bounds
        if (changed) clearOverlays()
        if (!changed && packet.mode == mapMode && mapImageHash == packet.imageHash && mapTexture != null) return
        mapId = packet.mapId
        mapMode = packet.mode
        bounds = packet.bounds
        CommonMapImageClient.reset()
        if (packet.imageHash.isBlank()) {
            mapLoadStatus = Component.translatable("svocraft.map.image.missing").string
            return
        }
        mapImageHash = packet.imageHash
        CommonMapImageClient.loadCached(packet.mapId, packet.mode, packet.imageHash)
    }

    fun applyLimits(packet: MapLimitsPacket) = boundaries.update(packet.limits)

    fun applyMarkers(packet: MapMarkersS2CPacket) {
        observing = packet.observing
        showTeammates = packet.showTeammates
        allowMarkers = packet.allowMarkers && !observing
        syncTeamMarkers = packet.syncTeamMarkers
        val previous = markers
        markers = linkedMapOf()
        for (dto in packet.markers) {
            if (!dto.x.isFinite() || !dto.z.isFinite()) continue
            val key = dto.type to dto.id
            // A fresh placement has a new id. Network jitter must never brighten the old one.
            val old = previous[key]?.lifetime
            val lifetime = if (old != null && dto.lifetime != null &&
                old.expiresAtMillis < dto.lifetime.expiresAtMillis) old else dto.lifetime
            val marker = dto.toMarker(lifetime)
            if (!showTeammates && (marker.type == CommonMapMarkerType.TEAMMATE ||
                    marker.type == CommonMapMarkerType.VEHICLE || marker.type == CommonMapMarkerType.WOUNDED)) continue
            if (marker.type == CommonMapMarkerType.PLAYER_MARKER &&
                (!allowMarkers || (!syncTeamMarkers && !isOwnMarker(marker)))) continue
            markers[key] = marker
        }
        if (target == packet.zone) return
        val now = Util.getMillis()
        origin = zone(now)
        target = packet.zone
        receivedAt = now
    }

    /** Interpolate the five-tick updates locally. Do not animate across a reset or teleport. */
    fun zone(now: Long = Util.getMillis()): MapZone? {
        val end = target ?: return null
        val start = origin ?: return end
        val t = ((now - receivedAt) / 250.0).coerceIn(0.0, 1.0)
        if (t >= 1.0 || start.areaX != end.areaX || start.areaZ != end.areaZ ||
            start.areaSize != end.areaSize || start.triggerSize != end.triggerSize ||
            hypot(end.triggerX - start.triggerX, end.triggerZ - start.triggerZ) > end.areaSize / 4) return end
        return end.copy(
            triggerX = start.triggerX + (end.triggerX - start.triggerX) * t,
            triggerZ = start.triggerZ + (end.triggerZ - start.triggerZ) * t,
        )
    }

    fun toggleType(type: CommonMapMarkerType) {
        if (!visibleTypes.remove(type)) visibleTypes.add(type)
    }

    fun isOwnMarker(marker: CommonMapMarker): Boolean =
        marker.type == CommonMapMarkerType.PLAYER_MARKER &&
            marker.ownerUuid != null && marker.ownerUuid == Minecraft.getInstance().player?.uuid

    private fun MapMarkerDto.toMarker(timing: MapPinLifetime?): CommonMapMarker {
        val label = when (type) {
            CommonMapMarkerType.VEHICLE ->
                Component.translatableWithFallback(name, name.substringAfterLast('.').replace('_', ' ').uppercase()).string
            CommonMapMarkerType.BASE -> Component.translatable(name).string
            else -> name
        }
        return CommonMapMarker(id, type, x, z, label, active, ownerUuid, timing, side, crew)
    }
}
