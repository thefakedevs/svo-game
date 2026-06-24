package ru.lavafrai.svogame.gameMod.svoex.usecases

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import kotlin.time.Duration.Companion.milliseconds

/** Async boundary for one pending SVOEX phase deadline. */
class ExtractionPhaseScheduler(
    private val scope: CoroutineScope,
    private val currentState: () -> GameServerState,
    private val onElapsed: (GameServerState.InGame) -> Unit,
) {
    private var job: Job? = null

    fun replace(game: ru.lavafrai.svogame.shared.models.game.status.OngoingGame, phase: ExtractionPhase, delayMillis: Long) {
        cancel()
        job = scope.launch {
            delay(delayMillis.coerceAtLeast(0L).milliseconds)
            val current = currentState() as? GameServerState.InGame ?: return@launch
            if (current.game == game && current.extractionState?.phase == phase) onElapsed(current)
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
    }
}
