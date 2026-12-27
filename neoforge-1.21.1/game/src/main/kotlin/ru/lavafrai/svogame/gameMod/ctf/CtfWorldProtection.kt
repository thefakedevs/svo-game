package ru.lavafrai.svogame.gameMod.ctf

import net.minecraft.core.BlockPos
import net.minecraft.world.level.Level
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.shared.models.Coordinates

/** Shared by the NeoForge listeners and the world-protection mixins. */
object CtfWorldProtection {
    /** The flag spawns one block above the stand and both sides must be able to reach it. */
    fun canPlaceStand(inGame: GameServerState.InGame, stand: Coordinates): Boolean {
        val map = inGame.game.mapInfo
        return listOf("attack", "defense").all { side ->
            map.violation(side, stand.dimension, stand.x + 0.5, stand.y + 1.0, stand.z + 0.5) == null
        }
    }

    fun shouldCancelExplosion(level: Level, inGame: GameServerState.InGame, x: Double, y: Double, z: Double): Boolean {
        val dimension = level.dimension().location().toString()
        return inGame.game.mapInfo.safezones.any { it.contains(dimension, x, y, z) }
    }

    fun shouldCancelBlockChange(level: Level, inGame: GameServerState.InGame, x: Double, y: Double, z: Double): Boolean =
        shouldCancelExplosion(level, inGame, x, y, z)

    fun protectsBlock(inGame: GameServerState.InGame, dimension: String, pos: BlockPos): Boolean =
        inGame.game.mapInfo.safezones.any { it.containsBlock(dimension, pos.x.toLong(), pos.y.toLong(), pos.z.toLong()) }
}
