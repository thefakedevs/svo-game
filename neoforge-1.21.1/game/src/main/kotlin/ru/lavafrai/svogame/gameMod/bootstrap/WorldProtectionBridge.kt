package ru.lavafrai.svogame.gameMod.bootstrap

import com.mojang.logging.LogUtils
import net.minecraft.world.entity.Entity
import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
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
        if (level.isClientSide) return false
        val inGame = activeProtectedMatch() ?: return false
        return CtfWorldProtection.shouldCancelExplosion(level, inGame, x, y, z)
    }

    fun protectsEntity(entity: Entity): Boolean {
        if (entity.level().isClientSide) return false
        val inGame = activeProtectedMatch() ?: return false
        return CtfWorldProtection.protectsBlock(inGame, entity.level().dimension().location().toString(), entity.blockPosition())
    }

    fun shouldCancelBlockChange(level: Level, x: Double, y: Double, z: Double): Boolean =
        shouldCancelBlockChange(level, x, y, z, null)

    fun shouldCancelBlockChange(level: Level, x: Double, y: Double, z: Double, entity: Entity?): Boolean {
        val inGame = activeProtectedMatch() ?: return false
        if (entity is ServerPlayer && SvoTeamResolver.hasObserverAccess(entity)) return false
        return CtfWorldProtection.shouldCancelBlockChange(level, inGame, x, y, z)
    }

    private fun activeProtectedMatch(): GameServerState.InGame? {
        if (!ActiveModeGuard.usesWorldProtection()) return null
        val runtime = MatchRuntimeAccess.currentOrNull() ?: return null
        if (!runtime.isStateInitialized()) return null
        return runtime.state as? GameServerState.InGame
    }
}
