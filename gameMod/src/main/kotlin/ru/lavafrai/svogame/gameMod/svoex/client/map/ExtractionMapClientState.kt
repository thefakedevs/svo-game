package ru.lavafrai.svogame.gameMod.svoex.client.map

import net.minecraft.resources.ResourceLocation
import ru.lavafrai.svogame.gameMod.svoex.map.EventMapBounds
import ru.lavafrai.svogame.gameMod.svoex.map.ExtractionMapMarker
import ru.lavafrai.svogame.gameMod.svoex.map.ExtractionMarkerType
import ru.lavafrai.svogame.gameMod.svoex.network.ExtractionMarkersS2CPacket
import ru.lavafrai.svogame.gameMod.svoex.network.ExtractionPointDto
import ru.lavafrai.svogame.gameMod.svoex.network.MapDefinitionS2CPacket
import java.util.UUID

object ExtractionMapClientState {
    var bounds: EventMapBounds = EventMapBounds.fallback()
    var mapId: String = "extraction"
    var mapMode: String = "tactical"
    var mapImageHash: String? = null
    var mapTexture: ResourceLocation? = null
    var mapLoadStatus: String = "Map not generated"

    val markers: MutableMap<UUID, ExtractionMapMarker> = linkedMapOf()
    val visibleTypes: MutableSet<ExtractionMarkerType> = ExtractionMarkerType.values().toMutableSet()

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
        mapLoadStatus = if (ExtractionMapImageClient.loadCached(packet.mapId, packet.mode, packet.imageHash)) {
            "Map loaded from cache"
        } else {
            "Waiting for map image"
        }
    }

    fun applyMarkers(packet: ExtractionMarkersS2CPacket) {
        markers.entries.removeIf { it.key != playerMarkerId }
        if (!packet.finalPhase) return
        packet.points.forEach { point ->
            markers[point.id] = point.toMarker()
        }
    }

    fun toggleType(type: ExtractionMarkerType) {
        if (!visibleTypes.remove(type)) {
            visibleTypes.add(type)
        }
    }

    fun setPlayerMarker(x: Double, z: Double) {
        markers[playerMarkerId] = ExtractionMapMarker(
            id = playerMarkerId,
            type = ExtractionMarkerType.PLAYER_MARKER,
            x = x,
            z = z,
            label = "My marker",
            active = true,
        )
        visibleTypes.add(ExtractionMarkerType.PLAYER_MARKER)
    }

    private fun ExtractionPointDto.toMarker(): ExtractionMapMarker = ExtractionMapMarker(
        id = id,
        type = type,
        x = x,
        z = z,
        label = name,
        active = active,
    )
}
