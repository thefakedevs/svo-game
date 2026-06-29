package ru.lavafrai.svogame.gameMod.bootstrap

import com.mojang.logging.LogUtils
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.Level
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.ctf.CtfWorldProtection
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess

/** Platform entry point called by bytecode mixins. */
object WorldProtectionBridge {
    var LOGGER: Logger = LogUtils.getLogger()

    fun getLogger(): Logger = LOGGER

    fun shouldCancelExplosion(level: Level, x: Double, y: Double, z: Double): Boolean {
        val inGame = activeCtfMatch() ?: return false
        return CtfWorldProtection.shouldCancelExplosion(level, inGame, x, y, z)
    }

    fun shouldCancelBlockChange(level: Level, x: Double, y: Double, z: Double): Boolean =
        shouldCancelBlockChange(level, x, y, z, null)

    fun shouldCancelBlockChange(level: Level, x: Double, y: Double, z: Double, entity: Entity?): Boolean {
        val inGame = activeCtfMatch() ?: return false
        return CtfWorldProtection.shouldCancelBlockChange(level, inGame, x, y, z)
    }

    private fun activeCtfMatch(): GameServerState.InGame? {
        if (!ActiveModeGuard.isCtfActive()) return null
        val runtime = MatchRuntimeAccess.currentOrNull() ?: return null
        if (!runtime.isStateInitialized()) return null
        return runtime.state as? GameServerState.InGame
    }
}
