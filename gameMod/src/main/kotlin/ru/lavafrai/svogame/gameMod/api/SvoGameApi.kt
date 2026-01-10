package ru.lavafrai.svogame.gameMod.api

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.server.GameController
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame

/**
 * Public API for external interaction with the SvO Game Mod.
 */
object SvoGameApi {
    private val controller: GameController?
        get() = GameController.getInstance()

    /**
     * returns true if the game controller is initialized.
     */
    fun isAvailable(): Boolean = controller != null

    /**
     * Gets the current game state object.
     * Returns Idle state if controller is not initialized.
     */
    fun getCurrentState(): GameServerState {
        return controller?.state ?: GameServerState.Idle
    }

    /**
     * Gets the active OngoingGame if one exists.
     */
    fun getActiveGame(): OngoingGame? {
        return controller?.getOngoingGameOrNull()
    }

    /**
     * Gets the team of a specific player.
     * Returns null if player is not in a team or systems are offline.
     */
    fun getPlayerTeam(player: ServerPlayer): SvoTeam? {
        return controller?.teams?.getPlayerTeam(player)
    }

    /**
     * Checks if the game is currently in progress (Preparation, Game, or Overtime phase).
     */
    fun isGameRunning(): Boolean {
        val state = getCurrentState()
        return state is GameServerState.InGame
    }
}

