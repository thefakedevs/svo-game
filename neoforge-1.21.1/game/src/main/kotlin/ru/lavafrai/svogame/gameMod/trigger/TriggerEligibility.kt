package ru.lavafrai.svogame.gameMod.trigger

import com.atsuishio.superbwarfare.data.vehicle.subdata.VehicleType
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity
import com.atsuishio.superbwarfare.item.curio.ParachuteItem
import net.minecraft.server.level.ServerPlayer
import net.neoforged.fml.ModList
import ru.lavafrai.svogame.gameMod.common.moderate.ModeratorManager
import ru.lavafrai.svogame.shared.models.MapInfoResult
import team.creative.playerrevive.server.PlayerReviveServer
import java.util.UUID

/** Tracks actual occupants, including passengers mounted through an intermediate seat. */
class TriggerEligibility(private val map: MapInfoResult.Success) {
    private val zone = requireNotNull(map.trigger)
    private val revive = ModList.get().isLoaded("playerrevive")
    private val descending = mutableSetOf<UUID>()
    private val parked = mutableMapOf<UUID, Landing>()

    private class Landing(val vehicle: VehicleEntity, var samples: Int = 0)

    fun remove(id: UUID) {
        parked.remove(id)
        descending.remove(id)
    }

    fun inside(player: ServerPlayer, side: String): Boolean {
        if (!player.isAlive || player.isRemoved || player.isSpectator || ModeratorManager.isModerating(player)) {
            remove(player.uuid)
            return false
        }
        val vehicle = vehicle(player)
        val eligibleSeat = when (vehicle?.vehicleType) {
            VehicleType.AIRPLANE, VehicleType.HELICOPTER, VehicleType.AIRSHIP, VehicleType.DRONE ->
                stationary(player.uuid, vehicle)
            else -> {
                parked.remove(player.uuid)
                true
            }
        }
        if (ParachuteItem.isParachuteOpen(player)) {
            descending.add(player.uuid)
            return false
        }
        if (player.onGround() || player.isInWater || vehicle != null) descending.remove(player.uuid)
        if (!eligibleSeat || player.uuid in descending || (revive && PlayerReviveServer.isBleeding(player))) return false

        val dimension = player.serverLevel().dimension().location().toString()
        return map.bounds.sameDimension(dimension) && zone.insideArea(player.x, player.z) &&
            map.violation(side, dimension, player.x, player.y, player.z, vehicle != null) == null &&
            map.safezones.none { it.contains(dimension, player.x, player.y, player.z) }
    }

    private fun stationary(id: UUID, vehicle: VehicleEntity): Boolean {
        // onGround alone also fires while taxiing. Near-zero speed alone accepts a hover.
        val grounded = vehicle.onGround() || vehicle.checkObbOnGroundCached()
        if (!grounded || vehicle.deltaMovement.horizontalDistanceSqr() > 0.0004 ||
            kotlin.math.abs(vehicle.y - vehicle.yo) > 0.02) {
            parked.remove(id)
            return false
        }
        val sample = parked[id]?.takeIf { it.vehicle === vehicle } ?: Landing(vehicle).also { parked[id] = it }
        if (sample.samples < SECOND) sample.samples++
        return sample.samples >= SECOND
    }

    private fun vehicle(player: ServerPlayer): VehicleEntity? {
        var current = player.vehicle
        var root: VehicleEntity? = null
        while (current != null) {
            if (current is VehicleEntity) root = current
            current = current.vehicle
        }
        return root
    }
}
