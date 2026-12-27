package ru.lavafrai.svogame.gameMod.svoex.map

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerType
import ru.lavafrai.svogame.gameMod.common.map.CommonMapPoint
import ru.lavafrai.svogame.gameMod.shared.api.ModeMapLayer
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.gameMod.svoex.state.SvoexPlayerStateStorage
import java.util.UUID

object ExtractionMapMarkerExporter : ModeMapLayer {
    override fun canView(player: ServerPlayer) = SvoexPlayerStateStorage.data(player.server).isAlive(player.uuid)

    override fun points(state: GameServerState.InGame, dimension: String): List<CommonMapPoint> {
        val extraction = state.extractionState ?: return emptyList()
        if (extraction.phase != ExtractionPhase.EVACUATION) return emptyList()
        return extraction.selectedEvacuationZones.mapIndexedNotNull { index, zone ->
            if (zone.dimension != dimension) return@mapIndexedNotNull null
            CommonMapPoint(
                id = UUID.nameUUIDFromBytes("svoex:evacuation:${zone.key}".toByteArray(Charsets.UTF_8)),
                type = CommonMapMarkerType.EVACUATION,
                name = "Evacuation ${index + 1}",
                x = zone.x + 0.5,
                y = zone.y.toDouble(),
                z = zone.z + 0.5,
                active = true,
            )
        }
    }
}
