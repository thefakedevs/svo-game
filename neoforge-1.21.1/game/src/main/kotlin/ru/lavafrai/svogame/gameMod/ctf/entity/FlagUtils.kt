package ru.lavafrai.svogame.gameMod.ctf.entity

import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard

object FlagUtils {
    fun startCarryFlag(player: Player, flag: FlagEntity): Boolean {
        if (!ActiveModeGuard.isCtfActive()) return false
        if (!isCarryingFlag(player)) {
            if (flag.startRiding(player, true)) {
                syncPassengers(player)
                return true
            }
        }
        return false
    }

    fun stopCarryFlag(player: Player, flag: FlagEntity): Boolean {
        if (isCarryingFlag(player)) {
            flag.stopRiding()
            syncPassengers(player)
            return true
        }
        return false
    }

    fun isCarryingFlag(player: Player): Boolean {
        return player.passengers.any { it is FlagEntity }
    }

    fun getCarriedFlag(player: Player): FlagEntity? {
        return player.passengers.find { it is FlagEntity } as? FlagEntity
    }

    private fun syncPassengers(player: Player) {
        val serverPlayer = player as? ServerPlayer ?: return
        val packet = ClientboundSetPassengersPacket(serverPlayer)
        serverPlayer.serverLevel().chunkSource.broadcastAndSend(serverPlayer, packet)
    }

    const val FLAG_CAPTURE_RADIUS = 3.0
}
