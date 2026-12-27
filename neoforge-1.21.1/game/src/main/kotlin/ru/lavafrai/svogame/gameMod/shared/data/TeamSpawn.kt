package ru.lavafrai.svogame.gameMod.shared.data

import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.portal.DimensionTransition
import net.minecraft.world.phys.Vec3
import ru.lavafrai.svogame.shared.models.Coordinates

/** One map target for joining alive and for the very first position of a new player entity. */
internal class TeamSpawn(private val level: ServerLevel, spawn: Coordinates) {
    private val pos = Vec3(spawn.x + 0.5, spawn.y + 0.5, spawn.z + 0.5)

    fun teleport(player: ServerPlayer) {
        player.teleportTo(level, pos.x, pos.y, pos.z, player.yRot, player.xRot)
        player.connection.resetPosition()
    }

    fun transition(previous: DimensionTransition) = DimensionTransition(
        level, pos, Vec3.ZERO, previous.yRot(), previous.xRot(), previous.postDimensionTransition(),
    )
}
