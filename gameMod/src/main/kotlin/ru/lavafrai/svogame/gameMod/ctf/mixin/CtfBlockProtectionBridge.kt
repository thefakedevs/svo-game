package ru.lavafrai.svogame.gameMod.ctf.mixin

import ru.lavafrai.svogame.gameMod.ctf.content.CtfContent
import net.minecraft.core.BlockPos
import net.minecraft.world.level.Level
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.ctf.model.ctfState
import ru.lavafrai.svogame.gameMod.ctf.model.*
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess

object CtfBlockProtectionBridge {
    @JvmStatic
    fun shouldCancelDestroy(level: Level, pos: BlockPos): Boolean {
        val runtime = MatchRuntimeAccess.currentOrNull() ?: return false
        if (!runtime.isCtfActive()) return false

        val state = runtime.state as? GameServerState.InGame ?: return false
        if (state.phase == GamePhase.Preparation) return false

        val stand = state.defenseFlagStand ?: return false
        if (stand.dimension != level.dimension().location().toString()) return false
        if (stand.x != pos.x.toLong() || stand.y != pos.y.toLong() || stand.z != pos.z.toLong()) return false

        return level.getBlockState(pos).block == CtfContent.FLAG_STAND.get()
    }
}
