package ru.lavafrai.svogame.gameMod.svoex.client.map

import ru.lavafrai.svogame.gameMod.svoex.map.EventMapBounds
import ru.lavafrai.svogame.gameMod.svoex.map.ExtractionMapMarker
import ru.lavafrai.svogame.gameMod.svoex.map.ExtractionMarkerType
import java.util.UUID

object ExtractionMapClientState {
    var bounds: EventMapBounds = EventMapBounds(
        minX = -1000,
        minZ = -1000,
        maxX = 1000,
        maxZ = 1000,
        imageWidth = 2048,
        imageHeight = 2048,
    )

    val markers: MutableMap<UUID, ExtractionMapMarker> = linkedMapOf()
    val visibleTypes: MutableSet<ExtractionMarkerType> = ExtractionMarkerType.values().toMutableSet()

    private val playerMarkerId: UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")

    init {
        resetMockMarkers()
    }

    fun resetMockMarkers() {
        markers.clear()
        addMockMarker(ExtractionMarkerType.EVACUATION, 0.0, -900.0, "Evacuation North")
        addMockMarker(ExtractionMarkerType.CONTAINER, 200.0, -100.0, "Container")
        addMockMarker(ExtractionMarkerType.POINT_OF_INTEREST, -400.0, 200.0, "Point of interest")
        addMockMarker(ExtractionMarkerType.SQUAD, 350.0, 150.0, "Squad")
        addMockMarker(ExtractionMarkerType.ENEMY_ACTIVITY, 650.0, -500.0, "Enemy activity")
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
        )
        visibleTypes.add(ExtractionMarkerType.PLAYER_MARKER)
    }

    private fun addMockMarker(type: ExtractionMarkerType, x: Double, z: Double, label: String) {
        val id = UUID.nameUUIDFromBytes("svoex-map-$type-$x-$z-$label".toByteArray(Charsets.UTF_8))
        markers[id] = ExtractionMapMarker(id, type, x, z, label)
    }
}
