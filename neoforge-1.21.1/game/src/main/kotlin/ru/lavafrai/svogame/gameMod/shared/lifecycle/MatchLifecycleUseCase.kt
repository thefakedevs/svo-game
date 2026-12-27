package ru.lavafrai.svogame.gameMod.shared.lifecycle

import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.api.events.GamePhaseChangedEvent
import ru.lavafrai.svogame.gameMod.shared.api.events.GameStartedEvent
import ru.lavafrai.svogame.gameMod.shared.api.events.SvoGameEvent
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard

/**
 * Owns generic match lifecycle publication and persistence rules.
 *
 * Mode-specific hydration and post-transition jobs are supplied by bootstrap/mode
 * adapters so this shared lifecycle layer never imports CTF or SVOEX packages.
 */
class MatchLifecycleUseCase(
    private val stateStore: MatchStateStore,
    private val logger: Logger,
    private val persistState: (GameServerState) -> Unit,
    private val clearPersistedState: (GameServerState.InGame?) -> Unit,
    private val publishCapabilities: (GameServerState) -> Unit,
    private val postEvent: (SvoGameEvent) -> Unit,
    private val phaseName: (GameServerState.InGame) -> String?,
) {
    fun transition(
        nextState: GameServerState,
        hydrate: (GameServerState) -> GameServerState = { it },
    ): GameServerState {
        val state = hydrate(nextState)
        val oldState = stateStore.require()
        logger.info("Transitioning to state: {}", state.javaClass.simpleName)
        ActiveModeGuard.setFromState(state)

        if (oldState !is GameServerState.InGame && state is GameServerState.InGame) {
            postEvent(GameStartedEvent(state.game))
        }

        if (oldState is GameServerState.InGame && state is GameServerState.InGame) {
            val oldPhase = phaseName(oldState)
            val newPhase = phaseName(state)
            if (oldPhase != null && newPhase != null && oldPhase != newPhase) {
                postEvent(GamePhaseChangedEvent(state.game, oldPhase, newPhase))
            }
        }

        stateStore.replace(state)
        if (state is GameServerState.Idle) {
            clearPersistedState(oldState as? GameServerState.InGame)
        } else {
            persistState(state)
        }
        publishCapabilities(state)
        return state
    }
}
