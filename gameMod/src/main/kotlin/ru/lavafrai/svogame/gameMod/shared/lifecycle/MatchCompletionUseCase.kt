package ru.lavafrai.svogame.gameMod.shared.lifecycle

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Owns the generic completion flow for an active match. */
class MatchCompletionUseCase(
    private val scope: CoroutineScope,
    private val logger: Logger,
    private val currentState: () -> GameServerState,
    private val announceOutcome: (OngoingGame, SvoTeam?) -> Unit,
    private val beforeTransitionToIdle: (OngoingGame) -> Unit,
    private val postGameEnded: (OngoingGame, SvoTeam?) -> Unit,
    private val transitionToIdle: () -> Unit,
    private val respondGameFinished: (SvoTeam?, OngoingGame) -> Unit,
    private val responseDelay: Duration = 10.seconds,
) {
    fun finish(wonTeam: SvoTeam?) {
        val state = currentState()
        val current = state as? GameServerState.InGame
        if (current == null) {
            logger.warn("Cannot finish game while state=$state")
            return
        }

        val game = current.game
        announceOutcome(game, wonTeam)
        postGameEnded(game, wonTeam)
        beforeTransitionToIdle(game)
        transitionToIdle()
        scope.launch {
            delay(responseDelay)
            respondGameFinished(wonTeam, game)
        }
    }
}
