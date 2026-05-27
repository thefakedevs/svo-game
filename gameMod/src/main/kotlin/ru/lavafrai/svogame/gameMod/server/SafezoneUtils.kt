package ru.lavafrai.svogame.gameMod.server

import com.mojang.logging.LogUtils
import net.minecraft.world.level.Level
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.mode.ActiveModeGuard
import ru.lavafrai.svogame.shared.models.AABB

object SafezoneUtils {
    var LOGGER: Logger = LogUtils.getLogger()

    fun getLogger(): Logger {
        return LOGGER
    }

    fun shouldCancelExplosion(level: Level, x: Double, y: Double, z: Double): Boolean {
        if (!ActiveModeGuard.isCtfActive()) return false
        val controller = GameController.getInstance() ?: return false
        if (!controller.isStateInitialized()) return false
        val state = controller.state
        val inGame = state as? GameServerState.InGame ?: return false

        val safezones = inGame.game.mapInfo.safezones
        val dimension = level.dimension().location().toString()

        return safezones.any { safezone ->
            isInsideSafezone(dimension, x, y, z, safezone)
        }
    }

    fun shouldCancelBlockChange(level: Level, x: Double, y: Double, z: Double): Boolean {
        if (!ActiveModeGuard.isCtfActive()) return false
        val controller = GameController.getInstance() ?: return false
        if (!controller.isStateInitialized()) return false
        val state = controller.state
        val inGame = state as? GameServerState.InGame ?: return false

        val safezones = inGame.game.mapInfo.safezones
        val dimension = level.dimension().location().toString()

        return safezones.any { safezone ->
            isInsideSafezone(dimension, x, y, z, safezone)
        }
    }

    private fun isInsideSafezone(dimension: String, x: Double, y: Double, z: Double, safezone: AABB): Boolean {
        val normalizedDim = dimension.removePrefix("minecraft:")
        val safeDim = safezone.dimension.removePrefix("minecraft:")

        if (safeDim != normalizedDim) {
            return false
        }

        // AABB uses Int/Long usually in this project?
        // Let's check AABB definition.
        // But here inputs are Double. Safezones likely Long coordinates.
        // Assuming block coordinates for safezones.

        // Let's mimic SafezoneListener logic precisely.
        // Logic in SafezoneListener:
        // val x = entity.blockPosition().x.toLong()
        // val inX = x in safezone.minX..safezone.maxX

        // So we should convert input double to long (block pos).
        val bx = net.minecraft.util.Mth.floor(x).toLong()
        val by = net.minecraft.util.Mth.floor(y).toLong()
        val bz = net.minecraft.util.Mth.floor(z).toLong()

        return bx >= safezone.minX && bx <= safezone.maxX &&
               by >= safezone.minY && by <= safezone.maxY &&
               bz >= safezone.minZ && bz <= safezone.maxZ
    }
}

