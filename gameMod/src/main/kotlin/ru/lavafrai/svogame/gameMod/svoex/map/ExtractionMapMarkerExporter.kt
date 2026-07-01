package ru.lavafrai.svogame.gameMod.svoex.map

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerType
import ru.lavafrai.svogame.gameMod.common.map.CommonMapServerState
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkerDto
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkersS2CPacket
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionZoneRef
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import java.util.UUID

object ExtractionMapMarkerExporter {
    fun sendSnapshotToPlayer(player: ServerPlayer, state: GameServerState?) {
        CommonMapServerState.sendSnapshotToPlayer(player, markersPacket(state))
    }

    fun broadcastMarkers(server: MinecraftServer, state: GameServerState?) {
        CommonMapServerState.broadcastMarkers(server, markersPacket(state))
    }

    fun markersPacket(state: GameServerState?): MapMarkersS2CPacket = MapMarkersS2CPacket(
        markers = extractionPointsFor(state),
    )

    private fun extractionPointsFor(state: GameServerState?): List<MapMarkerDto> {
        val inGame = state as? GameServerState.InGame ?: return emptyList()
        val extraction = inGame.extractionState ?: return emptyList()
        if (extraction.phase != ExtractionPhase.EVACUATION) return emptyList()
        return extraction.selectedEvacuationZones.mapIndexed { index, zone -> zone.toDto(index) }
    }

    private fun ExtractionZoneRef.toDto(index: Int): MapMarkerDto {
        val id = UUID.nameUUIDFromBytes("svoex:evacuation:$key".toByteArray(Charsets.UTF_8))
        return MapMarkerDto(
            type = CommonMapMarkerType.EVACUATION,
            id = id,
            name = "Evacuation ${index + 1}",
            x = x + 0.5,
            y = y.toDouble(),
            z = z + 0.5,
            active = true,
        )
    }
}
