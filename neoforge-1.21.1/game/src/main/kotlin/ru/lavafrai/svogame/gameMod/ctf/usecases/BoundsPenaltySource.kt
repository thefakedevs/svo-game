package ru.lavafrai.svogame.gameMod.ctf.usecases

import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource

/** Keep vanilla kill semantics while identifying only a match boundary timeout. */
class BoundsPenaltySource(player: ServerPlayer) : DamageSource(player.damageSources().genericKill().typeHolder()) {
    companion object {
        fun applyTo(player: ServerPlayer): Boolean {
            // SBW can redirect even lethal damage to a passenger's vehicle. Never
            // hit the vehicle if another mod has prevented the dismount.
            if (player.isPassenger) player.stopRiding()
            if (!player.isPassenger) player.hurt(BoundsPenaltySource(player), Float.MAX_VALUE)
            return !player.isAlive || player.isRemoved
        }
    }
}
