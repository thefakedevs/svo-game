package ru.lavafrai.svogame.gameMod.common.network

import ru.lavafrai.svogame.shared.redis.VoiceSquads
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.CancelTriggerRequest
import ru.lavafrai.svogame.shared.models.requests.EditStopRequest
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import ru.lavafrai.svogame.shared.models.report.ReportRecordingRequest

sealed class EventServerCommand {
    class WipeRequest(val request: PregameWipeRequest): EventServerCommand()
    class PrepareGame(val request: PrepareGameRequest): EventServerCommand()
    class AddPlayer(val request: AddPlayerRequest): EventServerCommand()
    class UpdateVoiceSquads(val snapshot: VoiceSquads): EventServerCommand()
    class CancelTrigger(val request: CancelTriggerRequest): EventServerCommand()
    class EditStop(val request: EditStopRequest): EventServerCommand()
    class CaptureReportRecording(val request: ReportRecordingRequest): EventServerCommand()
    class LookupReportRecording(val request: ReportRecordingRequest): EventServerCommand()
    class MarkReportRecording(val request: ReportRecordingRequest): EventServerCommand()
    class AbandonReportRecording(val request: ReportRecordingRequest): EventServerCommand()
    class ExportReportRecording(val request: ReportRecordingRequest): EventServerCommand()
}
