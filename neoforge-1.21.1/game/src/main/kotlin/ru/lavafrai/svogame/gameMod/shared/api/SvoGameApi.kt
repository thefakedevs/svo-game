package ru.lavafrai.svogame.gameMod.shared.api

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeView
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import java.util.UUID

/**
 * Public API for external interaction with the SvO Game Mod.
 */
object SvoGameApi {
    private val runtime: MatchRuntimeView?
        get() = MatchRuntimeAccess.currentOrNull()

    /**
     * returns true if the game runtime is initialized.
     */
    fun isAvailable(): Boolean = runtime != null

    /**
     * Gets the current game state object.
     * Returns Idle state if runtime is not initialized.
     */
    fun getCurrentState(): GameServerState {
        return runtime?.state ?: GameServerState.Idle
    }

    /**
     * Gets the active OngoingGame if one exists.
     */
    fun getActiveGame(): OngoingGame? {
        return runtime?.getOngoingGameOrNull()
    }

    /** Server-side only. Null until the first snapshot. An empty map explicitly clears all squad channels. */
    fun getVoiceSquads(matchId: UUID): Map<UUID, String>? =
        runtime?.voiceSquads?.takeIf { it.matchId == matchId }?.members

    /**
     * Gets the team of a specific player.
     * Returns null if player is not in a team or systems are offline.
     */
    fun getPlayerTeam(player: ServerPlayer): SvoTeam? {
        return runtime?.teams?.getPlayerTeam(player)
    }

    /**
     * Checks if the game is currently in progress (Preparation, Game, or Overtime phase).
     */
    fun isGameRunning(): Boolean {
        val state = getCurrentState()
        return state is GameServerState.InGame
    }
}

