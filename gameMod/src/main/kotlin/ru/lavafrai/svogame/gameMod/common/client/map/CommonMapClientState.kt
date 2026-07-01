package ru.lavafrai.svogame.gameMod.common.client.map

import net.minecraft.resources.ResourceLocation
import ru.lavafrai.svogame.gameMod.common.map.EventMapBounds
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarker
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerType
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkersS2CPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkerDto
import ru.lavafrai.svogame.gameMod.common.map.network.MapDefinitionS2CPacket
import java.util.UUID

object CommonMapClientState {
    var bounds: EventMapBounds = EventMapBounds.fallback()
    var mapId: String = "event"
    var mapMode: String = "tactical"
    var mapImageHash: String? = null
    var mapTexture: ResourceLocation? = null
    var mapLoadStatus: String = "Map not generated"

    val markers: MutableMap<UUID, CommonMapMarker> = linkedMapOf()
    val visibleTypes: MutableSet<CommonMapMarkerType> = CommonMapMarkerType.values().toMutableSet()

    private val playerMarkerId: UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")

    fun applyDefinition(packet: MapDefinitionS2CPacket) {
        mapId = packet.mapId
        mapMode = packet.mode
        bounds = packet.bounds
        if (packet.imageHash.isBlank()) {
            mapImageHash = null
            mapTexture = null
            mapLoadStatus = "Server map is not generated"
            return
        }
        if (mapImageHash == packet.imageHash && mapTexture != null) return
        mapImageHash = packet.imageHash
        mapTexture = null
        mapLoadStatus = if (CommonMapImageClient.loadCached(packet.mapId, packet.mode, packet.imageHash)) {
            "Map loaded from cache"
        } else {
            "Waiting for map image"
        }
    }

    fun applyMarkers(packet: MapMarkersS2CPacket) {
        markers.entries.removeIf { it.key != playerMarkerId }
        packet.markers.forEach { marker ->
            markers[marker.id] = marker.toMarker()
        }
    }

    fun toggleType(type: CommonMapMarkerType) {
        if (!visibleTypes.remove(type)) {
            visibleTypes.add(type)
        }
    }

    fun setPlayerMarker(x: Double, z: Double) {
        markers[playerMarkerId] = CommonMapMarker(
            id = playerMarkerId,
            type = CommonMapMarkerType.PLAYER_MARKER,
            x = x,
            z = z,
            label = "My marker",
            active = true,
        )
        visibleTypes.add(CommonMapMarkerType.PLAYER_MARKER)
    }

    private fun MapMarkerDto.toMarker(): CommonMapMarker = CommonMapMarker(
        id = id,
        type = type,
        x = x,
        z = z,
        label = name,
        active = active,
    )
}
