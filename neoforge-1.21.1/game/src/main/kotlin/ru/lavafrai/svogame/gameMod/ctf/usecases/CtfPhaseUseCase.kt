package ru.lavafrai.svogame.gameMod.ctf.usecases

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.modes.ctfRules
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.withGame
import ru.lavafrai.svogame.gameMod.ctf.model.ctfState
import ru.lavafrai.svogame.gameMod.ctf.model.withCtfState
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Owns CTF phase scheduling and win/transition decisions. */
class CtfPhaseUseCase(
    private val scope: CoroutineScope,
    private val logger: Logger,
    private val notification: CtfNotificationUseCase,
    private val currentState: () -> GameServerState,
    private val transition: (GameServerState) -> Unit,
    private val finishMatch: (SvoTeam?) -> Unit,
    private val ensureAttackWithinPreparationZone: (OngoingGame) -> Unit,
    private val isFlagCarriedByAttack: () -> Boolean,
    private val startOvertime: (OngoingGame) -> Unit,
    private val showPreparationCountdown: suspend (OngoingGame, Duration) -> Unit,
    private val showGameCountdown: suspend (OngoingGame) -> Unit,
    private val showOvertimeCountdown: suspend (OngoingGame) -> Unit,
) {
    private var phaseJob: Job? = null
    private var endJob: Job? = null
    private var overtimeJob: Job? = null
    private var scheduled: ScheduledPhase? = null

    private data class ScheduledPhase(val gameId: java.util.UUID, val phase: GamePhase)

    fun beginGameOrTechnicalDefeat(game: OngoingGame) {
        val current = currentState() as? GameServerState.InGame ?: return
        if (current.game.gameId != game.gameId || current.ctfState?.phase != GamePhase.Preparation) return
        val stand = current.ctfState?.defenseFlagStand
        if (stand == null) {
            logger.warn("Defense flag stand is not placed by game start — awarding technical victory to Attack.")
            finishMatch(SvoTeam.Attack)
            return
        }

        val now = Clock.System.now()
        val adjustedGame = if (now < game.expectedPreparationsEnd) {
            game.copy(expectedPreparationsEnd = now, expectedEnd = now + game.ctfRules.timeoutSeconds.seconds)
        } else game

        val ctf = current.ctfState ?: return
        transition(current.withGame(adjustedGame).withCtfState(ctf.copy(phase = GamePhase.Game)))
        ensureAttackWithinPreparationZone(adjustedGame)
        notification.gameEndTime(adjustedGame.expectedEnd)
        notification.gameStarted()
    }

    fun schedule(current: GameServerState.InGame) {
        val now = Clock.System.now()
        val game = current.game
        val ctf = current.ctfState ?: return
        if (now >= game.expectedPreparationsEnd && ctf.phase !in setOf(GamePhase.Game, GamePhase.Overtime)) {
            beginGameOrTechnicalDefeat(game)
            return
        }

        val nextScheduled = ScheduledPhase(game.gameId, ctf.phase)
        if (scheduled == nextScheduled) return
        cancel()
        scheduled = nextScheduled

        if (ctf.phase == GamePhase.Preparation) {
            val remaining = game.expectedPreparationsEnd - now
            if (remaining.isPositive()) {
                phaseJob = scope.launch {
                    showPreparationCountdown(game, remaining)
                    val afterCountdown = currentState()
                    if (afterCountdown is GameServerState.InGame && afterCountdown.game.gameId == game.gameId &&
                        afterCountdown.ctfState?.phase == GamePhase.Preparation) {
                        beginGameOrTechnicalDefeat(afterCountdown.game)
                    }
                }
            } else beginGameOrTechnicalDefeat(game)
        }

        if (ctf.phase == GamePhase.Game) scheduleGameEnd(game, now)
        if (ctf.phase == GamePhase.Overtime) {
            phaseJob = scope.launch { showOvertimeCountdown(game) }
            scheduleOvertimeMonitoring(game)
        }
    }

    fun cancel() {
        phaseJob?.cancel()
        endJob?.cancel()
        overtimeJob?.cancel()
        phaseJob = null
        endJob = null
        overtimeJob = null
        scheduled = null
    }

    private fun scheduleGameEnd(game: OngoingGame, now: kotlinx.datetime.Instant) {
        val remaining = game.expectedEnd - now
        if (!remaining.isPositive()) {
            finishMatch(SvoTeam.Defense)
            notification.defenseWonByTimeout()
            return
        }
        endJob = scope.launch {
            phaseJob?.join()
            delay(game.ctfRules.phaseDelayMs.milliseconds)
            phaseJob?.join()
            val untilBossbar = game.expectedEnd - Clock.System.now() - game.ctfRules.timerSeconds.seconds
            if (untilBossbar.isPositive()) delay(untilBossbar)
            showGameCountdown(game)
            val afterCountdown = currentState()
            if (afterCountdown is GameServerState.InGame && afterCountdown.game.gameId == game.gameId &&
                afterCountdown.ctfState?.phase == GamePhase.Game) {
                if (isFlagCarriedByAttack()) startOvertime(afterCountdown.game)
                else {
                    finishMatch(SvoTeam.Defense)
                    notification.defenseWonByTimeout()
                }
            }
        }
    }

    /** A single timer follows the persisted drop time, including after server recovery. */
    private fun scheduleOvertimeMonitoring(game: OngoingGame) {
        val rules = game.ctfRules
        overtimeJob = scope.launch {
            while (true) {
                val current = currentState() as? GameServerState.InGame ?: break
                val ctf = current.ctfState ?: break
                if (current.game.gameId != game.gameId || ctf.phase != GamePhase.Overtime) break
                val dropped = ctf.flagDroppedTime
                if (dropped != null) {
                    val left = dropped + rules.flagPickupSeconds.seconds - Clock.System.now()
                    if (!left.isPositive()) {
                        logger.info("Flag was not picked up in time. Defense wins.")
                        finishMatch(SvoTeam.Defense)
                        break
                    }
                    delay(minOf(left, rules.overtimeUpdateMs.milliseconds))
                } else {
                    if (!isFlagCarriedByAttack()) {
                        transition(current.withCtfState(ctf.copy(flagDroppedTime = Clock.System.now())))
                    }
                    delay(rules.overtimeUpdateMs.milliseconds)
                }
            }
        }
    }
}
