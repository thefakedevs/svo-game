package ru.lavafrai.svogame.gameMod.mc.entity

import net.minecraft.world.entity.player.Player
import ru.lavafrai.svogame.gameMod.mode.ActiveModeGuard

object FlagUtils {
    fun startCarryFlag(player: Player, flag: FlagEntity): Boolean {
        if (!ActiveModeGuard.isCtfActive()) return false
        if (!isCarryingFlag(player)) {
            if (flag.startRiding(player)) {
                return true
            }
        }
        return false
    }

    fun stopCarryFlag(player: Player, flag: FlagEntity): Boolean {
        if (isCarryingFlag(player)) {
            flag.stopRiding()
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

    const val FLAG_CAPTURE_RADIUS = 3.0
}
