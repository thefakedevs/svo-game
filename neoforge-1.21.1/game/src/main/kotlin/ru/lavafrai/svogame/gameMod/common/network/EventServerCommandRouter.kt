package ru.lavafrai.svogame.gameMod.common.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import org.slf4j.Logger
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch

/** Routes transport commands to lifecycle handlers without coupling transport to runtime internals. */
class EventServerCommandRouter(
    private val scope: CoroutineScope,
    private val network: NetworkConnector,
    private val logger: Logger,
    private val handlers: Handlers,
) {
    data class Handlers(
        val wipe: (EventServerCommand.WipeRequest) -> Unit,
        val prepareGame: (EventServerCommand.PrepareGame) -> Unit,
        val addPlayer: (EventServerCommand.AddPlayer) -> Unit,
        val voiceSquads: (EventServerCommand.UpdateVoiceSquads) -> Unit,
        val cancelTrigger: (EventServerCommand.CancelTrigger) -> Unit,
        val editStop: (EventServerCommand.EditStop) -> Unit,
        val captureReportRecording: (EventServerCommand.CaptureReportRecording) -> Unit,
        val lookupReportRecording: (EventServerCommand.LookupReportRecording) -> Unit,
        val markReportRecording: (EventServerCommand.MarkReportRecording) -> Unit,
        val abandonReportRecording: (EventServerCommand.AbandonReportRecording) -> Unit,
        val exportReportRecording: (EventServerCommand.ExportReportRecording) -> Unit,
    )

    fun start(): Job = scope.launch {
        network.events.consumeEach { event ->
            try {
                when (event) {
                    is EventServerCommand.WipeRequest -> handlers.wipe(event)
                    is EventServerCommand.PrepareGame -> handlers.prepareGame(event)
                    is EventServerCommand.AddPlayer -> handlers.addPlayer(event)
                    is EventServerCommand.UpdateVoiceSquads -> handlers.voiceSquads(event)
                    is EventServerCommand.CancelTrigger -> handlers.cancelTrigger(event)
                    is EventServerCommand.EditStop -> handlers.editStop(event)
                    is EventServerCommand.CaptureReportRecording -> handlers.captureReportRecording(event)
                    is EventServerCommand.LookupReportRecording -> handlers.lookupReportRecording(event)
                    is EventServerCommand.MarkReportRecording -> handlers.markReportRecording(event)
                    is EventServerCommand.AbandonReportRecording -> handlers.abandonReportRecording(event)
                    is EventServerCommand.ExportReportRecording -> handlers.exportReportRecording(event)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error("Server command {} failed, keeping the command channel open", event.javaClass.simpleName, e)
            }
        }
    }
}
