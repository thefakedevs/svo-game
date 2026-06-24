package ru.lavafrai.svogame.gameMod.svoex.usecases

import kotlinx.datetime.Clock
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import kotlin.time.Duration.Companion.milliseconds

/** Restores or schedules the single pending SVOEX phase deadline for an active match. */
class SvoexPhaseSchedulingUseCase(
    private val scheduler: ExtractionPhaseScheduler,
    private val logger: Logger,
    private val transition: (GameServerState.InGame, ExtractionPhase) -> Unit,
    private val complete: (GameServerState.InGame) -> Unit,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    fun resume(current: GameServerState.InGame) {
        val extraction = current.extractionState ?: return
        when {
            extraction.phase == ExtractionPhase.WARMUP -> transition(current, ExtractionPhase.ACTIVE)
            extraction.phase == ExtractionPhase.FINISHED -> Unit
            extraction.phaseEndsAtEpochMillis <= 0L -> transition(current, extraction.phase)
            else -> {
                val remainingMillis = extraction.phaseEndsAtEpochMillis - nowMillis()
                if (remainingMillis <= 0L) {
                    complete(current)
                } else {
                    logger.info("[SVOEX] Scheduling extraction phase end phase=${extraction.phase} in=${remainingMillis.milliseconds}")
                    scheduler.replace(current.game, extraction.phase, remainingMillis)
                }
            }
        }
    }

    fun cancel() = scheduler.cancel()
}
