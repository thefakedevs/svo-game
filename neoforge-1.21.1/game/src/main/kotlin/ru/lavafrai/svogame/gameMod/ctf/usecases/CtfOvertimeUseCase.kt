package ru.lavafrai.svogame.gameMod.ctf.usecases

import kotlinx.datetime.Clock
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.ctf.model.ctfState
import ru.lavafrai.svogame.gameMod.ctf.model.withCtfState
import ru.lavafrai.svogame.shared.models.SvoTeam

/** Applies the CTF overtime rules triggered by flag state changes. */
class CtfOvertimeUseCase(
    private val logger: Logger,
    private val currentState: () -> GameServerState,
    private val transition: (GameServerState) -> Unit,
    private val finishMatch: (SvoTeam?) -> Unit,
) {
    fun onFlagDropped() {
        val current = currentState() as? GameServerState.InGame ?: return
        val ctf = current.ctfState ?: return
        if (ctf.phase != GamePhase.Overtime || ctf.flagDroppedTime != null) return

        logger.info("Flag was dropped during overtime. Starting overtime countdown.")
        transition(current.withCtfState(ctf.copy(flagDroppedTime = Clock.System.now())))
    }

    fun onFlagPickedUp() {
        val current = currentState() as? GameServerState.InGame ?: return
        val ctf = current.ctfState ?: return
        if (ctf.phase != GamePhase.Overtime) return

        logger.info("Flag was picked up during overtime. Resetting timeout.")
        transition(current.withCtfState(ctf.copy(flagDroppedTime = null)))
    }

    fun onFlagDelivered() {
        val current = currentState() as? GameServerState.InGame ?: return
        if (current.ctfState?.phase != GamePhase.Overtime) return

        logger.info("Flag was delivered to defense stand during overtime. Attack wins!")
        finishMatch(SvoTeam.Attack)
    }
}
