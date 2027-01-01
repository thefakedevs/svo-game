package ru.lavafrai.svogame.gameMod.common.network

import kotlinx.coroutines.channels.Channel
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.EventServerCapabilities
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.report.ReportRecordingResponse

interface NetworkConnector {
    val events: Channel<EventServerCommand>
    fun publishCapabilities(capabilities: EventServerCapabilities)
    fun respondWipe(success: Boolean, message: String?, matchId: String? = null)
    fun respondWipeCompleted(matchId: String? = null)
    fun respondGamePrepared(success: Boolean, message: String?, ongoingGame: OngoingGame?, matchId: String? = null)
    fun respondAddPlayer(success: Boolean, message: String?, requestId: String? = null)
    fun respondCancelTrigger(requestId: String, success: Boolean, message: String?)
    fun respondEditStopped(success: Boolean, message: String?)
    fun respondEdit(response: ru.lavafrai.svogame.shared.models.responses.EditStopResponse, durable: Boolean = true) =
        respondEditStopped(response.success, response.message)
    fun respondGameFinished(wonTeam: SvoTeam?, ongoingGame: OngoingGame)
    fun respondReportRecordingCapture(response: ReportRecordingResponse) {}
    fun respondReportRecordingMark(response: ReportRecordingResponse) {}
    fun respondReportRecordingExport(response: ReportRecordingResponse) {}
    /** A roster edit changes the current round, never its lifecycle. Only proxy edits need an acknowledgement. */
    fun saveRoster(state: GameServerState.InGame, request: AddPlayerRequest?) {
        storeState(state)
        if (request != null) respondAddPlayer(true, null, request.requestId)
    }
    fun close() {}
    fun checkpoint(state: GameServerState.InGame) = storeState(state)
    fun clearState(previous: GameServerState.InGame? = null)
    fun storeState(state: GameServerState)
    fun loadStateOrNull(): GameServerState
}

