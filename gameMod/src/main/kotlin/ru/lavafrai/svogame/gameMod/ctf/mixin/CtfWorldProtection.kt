package ru.lavafrai.svogame.gameMod.ctf.mixin

import net.minecraft.util.Mth
import net.minecraft.world.level.Level
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.shared.models.AABB

/** CTF world-protection policy used by the platform mixin adapter. */
object CtfWorldProtection {
    fun shouldCancelExplosion(level: Level, inGame: GameServerState.InGame, x: Double, y: Double, z: Double): Boolean {
        val dimension = level.dimension().location().toString()
        return inGame.game.mapInfo.safezones.any { safezone -> isInsideSafezone(dimension, x, y, z, safezone) }
    }

    fun shouldCancelBlockChange(level: Level, inGame: GameServerState.InGame, x: Double, y: Double, z: Double): Boolean =
        shouldCancelExplosion(level, inGame, x, y, z)

    private fun isInsideSafezone(dimension: String, x: Double, y: Double, z: Double, safezone: AABB): Boolean {
        if (safezone.dimension.removePrefix("minecraft:") != dimension.removePrefix("minecraft:")) return false
        val bx = Mth.floor(x).toLong()
        val by = Mth.floor(y).toLong()
        val bz = Mth.floor(z).toLong()
        return bx in safezone.minX..safezone.maxX && by in safezone.minY..safezone.maxY && bz in safezone.minZ..safezone.maxZ
    }
}
