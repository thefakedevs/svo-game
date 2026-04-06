package ru.lavafrai.svogame.duelpit

import net.minecraft.server.level.ServerPlayer

internal object DuelPitTeleport {
    fun teleportToOverworldSpawn(player: ServerPlayer) {
        val level = player.server.overworld()
        val pos = level.sharedSpawnPos
        player.teleportTo(
            level,
            pos.x.toDouble() + 0.5,
            pos.y.toDouble() + 0.5,
            pos.z.toDouble() + 0.5,
            player.yRot,
            player.xRot,
        )
    }
}
