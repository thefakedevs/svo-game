package ru.lavafrai.svogame.gameMod.bootstrap.mixin

import com.mojang.logging.LogUtils
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.Level
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.ctf.mixin.CtfWorldProtection
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.svoex.mixin.SvoexWorldProtection

/**
 * Platform entry point called by bytecode mixins.
 * It only finds the active mode policy; each mode owns its own protection rules.
 */
object WorldProtectionBridge {
    var LOGGER: Logger = LogUtils.getLogger()

    fun getLogger(): Logger = LOGGER

    fun shouldCancelExplosion(level: Level, x: Double, y: Double, z: Double): Boolean {
        val inGame = activeMatch() ?: return false
        return when {
            ActiveModeGuard.isCtfActive() -> CtfWorldProtection.shouldCancelExplosion(level, inGame, x, y, z)
            ActiveModeGuard.isExtractionActive() -> SvoexWorldProtection.shouldCancelExplosion(level, inGame, x, y, z)
            else -> false
        }
    }

    fun shouldCancelBlockChange(level: Level, x: Double, y: Double, z: Double): Boolean =
        shouldCancelBlockChange(level, x, y, z, null)

    fun shouldCancelBlockChange(level: Level, x: Double, y: Double, z: Double, entity: Entity?): Boolean {
        val inGame = activeMatch() ?: return false
        return when {
            ActiveModeGuard.isCtfActive() -> CtfWorldProtection.shouldCancelBlockChange(level, inGame, x, y, z)
            ActiveModeGuard.isExtractionActive() -> SvoexWorldProtection.shouldCancelBlockChange(level, x, y, z, entity)
            else -> false
        }
    }

    private fun activeMatch(): GameServerState.InGame? {
        if (!ActiveModeGuard.isCtfActive() && !ActiveModeGuard.isExtractionActive()) return null
        val runtime = MatchRuntimeAccess.currentOrNull() ?: return null
        if (!runtime.isStateInitialized()) return null
        return runtime.state as? GameServerState.InGame
    }
}
