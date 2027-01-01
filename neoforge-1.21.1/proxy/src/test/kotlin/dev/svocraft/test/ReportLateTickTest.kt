package dev.svocraft.test

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
import ru.lavafrai.svogame.shared.models.report.ReportArchiveStatus
import ru.lavafrai.svogame.shared.models.report.ReportRecordingStatus
import ru.lavafrai.svogame.velocity.report.ReportArchiveStatusClient
import ru.lavafrai.svogame.velocity.report.ReportArchiveStarter
import ru.lavafrai.svogame.velocity.report.ReportCheckRequester
import ru.lavafrai.svogame.velocity.report.ReportCheckResult
import ru.lavafrai.svogame.velocity.report.ReportCheckRole
import ru.lavafrai.svogame.velocity.report.ReportCheckStatus
import ru.lavafrai.svogame.velocity.report.ReportDeliveryResult
import ru.lavafrai.svogame.velocity.report.ReportDeliveryUpdateClient
import ru.lavafrai.svogame.velocity.report.ReportFollowUpService
import ru.lavafrai.svogame.velocity.report.ReportRecordTickClient
import ru.lavafrai.svogame.velocity.report.ReportRecordingPosition
import ru.lavafrai.svogame.velocity.report.ReportReplayConfirmation
import ru.lavafrai.svogame.velocity.report.ReportReplayMarker
import ru.lavafrai.svogame.velocity.report.ReportReplayMarkerResult
import ru.lavafrai.svogame.velocity.report.ReportSubmission
import ru.lavafrai.svogame.velocity.report.ReportUpdateResult
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

private val lateRecordingId: UUID = UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff")

internal fun testReportLateTick() {
    latePostTickRules()
    recordTickPut()
    lateFollowUpReconcile()
    println("PASS late record-tick POST/PUT, zero/conflict/mismatch and follow-up reconciliation")
}

private fun latePostTickRules() {
    val original = syntheticReport(recordTick = null)
    val known = syntheticReceipt(original).copy(recordTick = 10_020L)
    LocalReportServer { _, attempt ->
        if (attempt == 1) StubReportReply(0, closeWithoutResponse = true)
        else StubReportReply(200, savedResponseJson(original, known))
    }.use { server ->
        val result = runBlocking { httpClient(server).deliver(original) }
        check(result is ReportDeliveryResult.Stored) { result }
        check(result.receipt?.recordTick == 10_020L)
        check(server.requests.size == 2 && server.requests[0].body == server.requests[1].body)
        val root = Json.parseToJsonElement(server.requests.first().body).jsonObject
        check(root.getValue("recordTick") == JsonNull)
    }

    val zero = syntheticReport(recordTick = 0L)
    LocalReportServer { _, _ ->
        StubReportReply(200, savedResponseJson(zero, syntheticReceipt(zero)))
    }.use { server ->
        check(runBlocking { httpClient(server).deliver(zero) } is ReportDeliveryResult.Stored)
    }
    LocalReportServer { _, _ ->
        StubReportReply(200, savedResponseJson(zero, syntheticReceipt(zero).copy(recordTick = 1L)))
    }.use { server ->
        val result = runBlocking { httpClient(server).deliver(zero) }
        check(result == ReportDeliveryResult.Failed(ru.lavafrai.svogame.velocity.report.ReportDeliveryError.UNDETERMINED))
    }
    LocalReportServer { _, _ ->
        StubReportReply(200, savedResponseJson(original, syntheticReceipt(original).copy(recordTick = -1L)))
    }.use { server ->
        val result = runBlocking { httpClient(server).deliver(original) }
        check(result == ReportDeliveryResult.Failed(ru.lavafrai.svogame.velocity.report.ReportDeliveryError.UNDETERMINED))
    }
    val nonNull = syntheticReport(recordTick = 10_020L)
    LocalReportServer { _, _ ->
        StubReportReply(200, savedResponseJson(nonNull, syntheticReceipt(nonNull).copy(recordTick = null)))
    }.use { server ->
        val result = runBlocking { httpClient(server).deliver(nonNull) }
        check(result == ReportDeliveryResult.Failed(ru.lavafrai.svogame.velocity.report.ReportDeliveryError.UNDETERMINED))
    }
}

private fun recordTickPut() {
    val report = syntheticReport(recordTick = null)
    LocalReportServer { _, attempt ->
        if (attempt == 1) StubReportReply(500)
        else StubReportReply(200, recordTickDto(report.reportId, 10_020L))
    }.use { server ->
        val result = runBlocking { httpClient(server).updateRecordTick(report.reportId, 10_020L) }
        check(result == ReportUpdateResult.SAVED) { result }
        check(server.requests.size == 2)
        check(server.requests[0].body == server.requests[1].body)
        val request = server.requests.first()
        check(request.method == "PUT" && request.path == "/api/reports/${report.reportId}/record-tick")
        check(Json.parseToJsonElement(request.body).jsonObject.getValue("recordTick").jsonPrimitive.content == "10020")
    }
    LocalReportServer { _, _ -> StubReportReply(409) }.use { server ->
        val result = runBlocking { httpClient(server).updateRecordTick(report.reportId, 10_020L) }
        check(result == ReportUpdateResult.CONFLICT && server.requests.size == 1)
    }
    LocalReportServer { _, _ -> StubReportReply(200, recordTickDto(report.reportId, 999L)) }.use { server ->
        val result = runBlocking { httpClient(server).updateRecordTick(report.reportId, 10_020L) }
        check(result == ReportUpdateResult.UNDETERMINED)
    }
    LocalReportServer { _, _ -> StubReportReply(200) }.use { server ->
        val result = runBlocking { httpClient(server).updateRecordTick(report.reportId, -1L) }
        check(result == ReportUpdateResult.REJECTED && server.requests.isEmpty())
    }
    LocalReportServer { _, _ -> StubReportReply(200, recordTickDto(report.reportId, 0L)) }.use { server ->
        val result = runBlocking { httpClient(server).updateRecordTick(report.reportId, 0L) }
        check(result == ReportUpdateResult.SAVED)
    }
}

private fun recordTickDto(reportId: UUID, tick: Long): String =
    "{\"reportId\":\"$reportId\",\"recordTick\":$tick,\"updatedAt\":\"2027-01-01T12:00:00.123456Z\"}"

private class LateMarker(
    private val confirmation: ReportReplayConfirmation,
    private val events: CopyOnWriteArrayList<String>,
) : ReportReplayMarker {
    override suspend fun confirmAccepted(report: ReportSubmission): ReportReplayMarkerResult = confirmation.result
    override suspend fun confirmAcceptedWithPosition(report: ReportSubmission): ReportReplayConfirmation {
        events += "mark"
        return confirmation
    }
}

private class LateTicks(
    private val events: CopyOnWriteArrayList<String>,
    var result: ReportUpdateResult,
) : ReportRecordTickClient {
    val calls = AtomicInteger()
    override suspend fun updateRecordTick(reportId: UUID, recordTick: Long): ReportUpdateResult {
        calls.incrementAndGet()
        events += "tick:$recordTick"
        return result
    }
}

private class LateStarter(private val events: CopyOnWriteArrayList<String>) : ReportArchiveStarter {
    val reports = CopyOnWriteArrayList<ReportSubmission>()
    override suspend fun startExport(report: ReportSubmission): ReportRecordingStatus {
        events += "export"
        reports += report
        return ReportRecordingStatus.PROCESSING
    }
}

private class LateStatuses : ReportArchiveStatusClient {
    val calls = CopyOnWriteArrayList<Pair<ReportArchiveStatus, String?>>()
    override suspend fun updateArchiveStatus(
        reportId: UUID,
        status: ReportArchiveStatus,
        error: String?,
    ): ReportUpdateResult {
        calls += status to error
        return ReportUpdateResult.SAVED
    }
}

private fun lateService(
    scope: CoroutineScope,
    marker: ReportReplayMarker,
    ticks: ReportRecordTickClient?,
    starter: ReportArchiveStarter?,
    statuses: ReportArchiveStatusClient?,
) = ReportFollowUpService(
    scope = scope,
    requester = object : ReportCheckRequester {
        override suspend fun request(playerUuid: UUID) = ReportCheckResult(ReportCheckStatus.CONTROLLER_ABSENT)
    },
    updates = object : ReportDeliveryUpdateClient {
        override suspend fun updateDelivery(
            reportId: UUID,
            role: ReportCheckRole,
            playerUuid: UUID,
            result: ReportCheckResult,
        ) = ReportUpdateResult.SAVED
    },
    logger = LoggerFactory.getLogger("ReportLateTickTest"),
    replayMarker = marker,
    recordTicks = ticks,
    archiveStatuses = statuses,
    archiveStarter = starter,
)

private fun lateFollowUpReconcile() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
        val events = CopyOnWriteArrayList<String>()
        val marker = LateMarker(ReportReplayConfirmation(
            ReportReplayMarkerResult.CONFIRMED,
            ReportRecordingPosition(lateRecordingId.toString(), 10_020L),
        ), events)
        val ticks = LateTicks(events, ReportUpdateResult.SAVED)
        val starter = LateStarter(events)
        val service = lateService(scope, marker, ticks, starter, null)
        val report = syntheticReport(recordTick = null)
        val receipt = syntheticReceipt(report)
        runBlocking { service.processReplay(report, receipt) }
        check(events == listOf("mark", "tick:10020", "export")) { events }
        check(starter.reports.single().recordingTick == 10_020L)
        check(starter.reports.single().recordingId == lateRecordingId.toString())
        events.clear()
        runBlocking { service.processReplay(report, receipt.copy(recordTick = 10_020L)) }
        check(events == listOf("export")) { events }
        check(ticks.calls.get() == 1 && starter.reports.size == 2)

        val conflictEvents = CopyOnWriteArrayList<String>()
        val conflictTicks = LateTicks(conflictEvents, ReportUpdateResult.CONFLICT)
        val conflictStarter = LateStarter(conflictEvents)
        val conflict = lateService(scope, marker, conflictTicks, conflictStarter, null)
        runBlocking { conflict.processReplay(report, receipt) }
        check(conflictStarter.reports.isEmpty())
        conflictTicks.result = ReportUpdateResult.SAVED
        runBlocking { conflict.processReplay(report, receipt) }
        check(conflictStarter.reports.isEmpty() && conflictTicks.calls.get() == 1)

        val retryEvents = CopyOnWriteArrayList<String>()
        val retryTicks = LateTicks(retryEvents, ReportUpdateResult.UNDETERMINED)
        val retryStarter = LateStarter(retryEvents)
        val retry = lateService(scope, marker, retryTicks, retryStarter, null)
        runBlocking { retry.processReplay(report, receipt) }
        check(retryStarter.reports.isEmpty())
        retryTicks.result = ReportUpdateResult.SAVED
        runBlocking { retry.processReplay(report, receipt) }
        check(retryTicks.calls.get() == 2 && retryStarter.reports.size == 1)

        val mismatchStarter = LateStarter(CopyOnWriteArrayList())
        val mismatchStatuses = LateStatuses()
        val mismatch = lateService(scope, marker, LateTicks(CopyOnWriteArrayList(), ReportUpdateResult.SAVED), mismatchStarter, mismatchStatuses)
        runBlocking { mismatch.processReplay(report, receipt.copy(recordTick = 9_999L)) }
        check(mismatchStarter.reports.isEmpty() && mismatchStatuses.calls.isEmpty())

        val zeroEvents = CopyOnWriteArrayList<String>()
        val zeroMarker = LateMarker(ReportReplayConfirmation(
            ReportReplayMarkerResult.SOURCE_CLOSED,
            ReportRecordingPosition(lateRecordingId.toString(), 0L),
        ), zeroEvents)
        val zeroTicks = LateTicks(zeroEvents, ReportUpdateResult.SAVED)
        val zeroStarter = LateStarter(zeroEvents)
        val zero = lateService(scope, zeroMarker, zeroTicks, zeroStarter, null)
        runBlocking { zero.processReplay(report, receipt) }
        check(zeroEvents == listOf("mark", "tick:0", "export")) { zeroEvents }
        check(zeroStarter.reports.single().recordingTick == 0L)

        val unavailableStatuses = LateStatuses()
        val unavailableMarker = LateMarker(ReportReplayConfirmation(ReportReplayMarkerResult.UNAVAILABLE, null), CopyOnWriteArrayList())
        val unavailableStarter = LateStarter(CopyOnWriteArrayList())
        val unavailable = lateService(scope, unavailableMarker, null, unavailableStarter, unavailableStatuses)
        runBlocking { unavailable.processReplay(report, receipt) }
        check(unavailableStarter.reports.isEmpty())
        check(unavailableStatuses.calls.single().first == ReportArchiveStatus.UNAVAILABLE)
    } finally {
        scope.cancel()
    }
}
