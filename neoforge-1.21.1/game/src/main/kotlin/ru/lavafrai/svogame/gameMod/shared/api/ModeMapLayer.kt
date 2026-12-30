package ru.lavafrai.svogame.gameMod.shared.api

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.map.CommonMapPoint
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.shared.models.Coordinates

/**
 * Read-only projection of a running match, queried on the server thread.
 * Mode-owned points and squares are public objectives. Player positions and
 * private pins are filtered separately by the common map service.
 */
interface ModeMapLayer {
    fun canView(player: ServerPlayer): Boolean = true
    fun points(state: GameServerState.InGame, dimension: String): List<CommonMapPoint> = emptyList()
    fun zone(state: GameServerState.InGame, dimension: String): MapZone? = null

    /** A private destination, distinct from the public map layer, for the current flag carrier. */
    fun flagDestination(state: GameServerState.InGame, player: ServerPlayer, side: String?): Coordinates? = null

    object Empty : ModeMapLayer
}

/** World coordinates of the two centers, and full side lengths in blocks. */
data class MapZone(
    val areaX: Double, val areaZ: Double, val areaSize: Double,
    val triggerX: Double, val triggerZ: Double, val triggerSize: Double,
) {
    init {
        require(areaX.isFinite() && areaZ.isFinite() && triggerX.isFinite() && triggerZ.isFinite())
        require(areaSize.isFinite() && triggerSize.isFinite() && triggerSize > 0 && triggerSize <= areaSize)
        val offset = (areaSize - triggerSize) / 2 + 1e-7
        require(kotlin.math.abs(areaX - triggerX) <= offset && kotlin.math.abs(areaZ - triggerZ) <= offset) {
            "The trigger must fit inside the map zone"
        }
    }
}
