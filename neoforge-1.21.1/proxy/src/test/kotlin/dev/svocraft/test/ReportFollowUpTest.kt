package dev.svocraft.test

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.slf4j.LoggerFactory
import ru.lavafrai.svogame.velocity.report.ReportCheckRequester
import ru.lavafrai.svogame.velocity.report.ReportCheckResult
import ru.lavafrai.svogame.velocity.report.ReportDeliveryResult
import ru.lavafrai.svogame.velocity.report.ReportHttpClient
import ru.lavafrai.svogame.velocity.report.ReportRetryPolicy
import ru.lavafrai.svogame.velocity.report.ReportCheckRole
import ru.lavafrai.svogame.velocity.report.ReportCheckStatus
import ru.lavafrai.svogame.velocity.report.ReportDeliveryUpdateClient
import ru.lavafrai.svogame.velocity.report.ReportFollowUpService
import ru.lavafrai.svogame.velocity.report.ReportReplayMarker
import ru.lavafrai.svogame.velocity.report.ReportReplayMarkerResult
import ru.lavafrai.svogame.velocity.report.ReportSubmission
import ru.lavafrai.svogame.velocity.report.ReportUpdateResult
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

private data class UpdateCall(
    val reportId: UUID,
    val role: ReportCheckRole,
    val playerUuid: UUID,
    val result: ReportCheckResult,
)

private class FakeCheckRequester(
    private val handler: (UUID) -> ReportCheckResult,
) : ReportCheckRequester {
    val calls = ConcurrentHashMap<UUID, AtomicInteger>()
    var beforeResult: (suspend (UUID) -> Unit)? = null

    override suspend fun request(playerUuid: UUID): ReportCheckResult {
        calls.computeIfAbsent(playerUuid) { AtomicInteger() }.incrementAndGet()
        beforeResult?.invoke(playerUuid)
        return handler(playerUuid)
    }

    fun count(uuid: UUID): Int = calls[uuid]?.get() ?: 0
}

private class FakeDeliveryUpdates : ReportDeliveryUpdateClient {
    val calls = CopyOnWriteArrayList<UpdateCall>()
    var handler: (UpdateCall, Int) -> ReportUpdateResult = { _, _ -> ReportUpdateResult.SAVED }

    override suspend fun updateDelivery(
        reportId: UUID,
        role: ReportCheckRole,
        playerUuid: UUID,
        result: ReportCheckResult,
    ): ReportUpdateResult {
        val call = UpdateCall(reportId, role, playerUuid, result)
        calls += call
        return handler(call, calls.size)
    }
}

private fun followUp(
    requester: ReportCheckRequester,
    updates: ReportDeliveryUpdateClient,
    marker: ReportReplayMarker? = null,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) = ReportFollowUpService(
    scope = scope,
    requester = requester,
    updates = updates,
    logger = LoggerFactory.getLogger("ReportFollowUpTest"),
    replayMarker = marker,
)

internal fun testReportFollowUp() {
    independentRolesAndStatuses()
    previouslySavedRole()
    competingReceipts()
    retrySameResultAndConflict()
    independentFailure()
    nonBlockingScheduling()
    recordingMarkerBoundary()
    localEndToEndFlow()
    println("PASS report follow-up roles, exact IDs, absence, BUSY, retries, conflicts and races")
}

private fun independentRolesAndStatuses() {
    val report = syntheticReport()
    val receipt = syntheticReceipt(report)
    val requester = FakeCheckRequester { uuid ->
        ReportCheckResult(
            ReportCheckStatus.ACCEPTED,
            if (uuid == syntheticReporterId) syntheticReporterCheckId else syntheticReportedCheckId,
        )
    }
    val updates = FakeDeliveryUpdates()
    runBlocking { followUp(requester, updates).process(report, receipt) }
    check(requester.count(syntheticReporterId) == 1 && requester.count(syntheticReportedId) == 1)
    check(updates.calls.size == 2)
    val reporter = updates.calls.single { it.role == ReportCheckRole.REPORTER }
    val reported = updates.calls.single { it.role == ReportCheckRole.REPORTED }
    check(reporter.playerUuid == syntheticReporterId && reporter.result.checkId == syntheticReporterCheckId)
    check(reported.playerUuid == syntheticReportedId && reported.result.checkId == syntheticReportedCheckId)
    check(reporter.result.checkId != reported.result.checkId)

    val absentRequester = FakeCheckRequester { uuid ->
        if (uuid == syntheticReporterId) ReportCheckResult(ReportCheckStatus.CONTROLLER_ABSENT)
        else ReportCheckResult(ReportCheckStatus.BUSY)
    }
    val absentUpdates = FakeDeliveryUpdates()
    runBlocking { followUp(absentRequester, absentUpdates).process(report, receipt) }
    check(absentUpdates.calls.single { it.role == ReportCheckRole.REPORTER }.result.status ==
        ReportCheckStatus.CONTROLLER_ABSENT)
    val busy = absentUpdates.calls.single { it.role == ReportCheckRole.REPORTED }.result
    check(busy.status == ReportCheckStatus.BUSY && busy.checkId == null)

    val postIdRequester = FakeCheckRequester { uuid ->
        if (uuid == syntheticReporterId) {
            ReportCheckResult(ReportCheckStatus.SEND_FAILED, syntheticReporterCheckId, "synthetic send failure")
        } else {
            ReportCheckResult(ReportCheckStatus.PLAYER_LEFT, syntheticReportedCheckId, "synthetic player left")
        }
    }
    val postIdUpdates = FakeDeliveryUpdates()
    runBlocking { followUp(postIdRequester, postIdUpdates).process(report, receipt) }
    check(postIdUpdates.calls.single { it.role == ReportCheckRole.REPORTER }.result.checkId == syntheticReporterCheckId)
    check(postIdUpdates.calls.single { it.role == ReportCheckRole.REPORTED }.result.checkId == syntheticReportedCheckId)
}

private fun previouslySavedRole() {
    val report = syntheticReport()
    val receipt = syntheticReceipt(
        report,
        reporterStatus = ReportCheckStatus.ACCEPTED,
        reporterCheckId = syntheticReporterCheckId,
    )
    val requester = FakeCheckRequester {
        ReportCheckResult(ReportCheckStatus.ACCEPTED, syntheticReportedCheckId)
    }
    val updates = FakeDeliveryUpdates()
    runBlocking { followUp(requester, updates).process(report, receipt) }
    check(requester.count(syntheticReporterId) == 0)
    check(requester.count(syntheticReportedId) == 1)
    check(updates.calls.size == 1 && updates.calls.single().role == ReportCheckRole.REPORTED)
}

private fun competingReceipts() {
    val report = syntheticReport()
    val receipt = syntheticReceipt(report)
    val requester = FakeCheckRequester { uuid ->
        ReportCheckResult(
            ReportCheckStatus.ACCEPTED,
            if (uuid == syntheticReporterId) syntheticReporterCheckId else syntheticReportedCheckId,
        )
    }
    requester.beforeResult = { delay(40L) }
    val updates = FakeDeliveryUpdates()
    val service = followUp(requester, updates)
    runBlocking {
        (1..8).map { async(Dispatchers.Default) { service.process(report, receipt) } }.awaitAll()
    }
    check(requester.count(syntheticReporterId) == 1) { requester.calls }
    check(requester.count(syntheticReportedId) == 1) { requester.calls }
    check(updates.calls.size == 2) { updates.calls }
}

private fun retrySameResultAndConflict() {
    val report = syntheticReport()
    val receipt = syntheticReceipt(report)
    val requester = FakeCheckRequester { uuid ->
        ReportCheckResult(
            ReportCheckStatus.ACCEPTED,
            if (uuid == syntheticReporterId) syntheticReporterCheckId else syntheticReportedCheckId,
        )
    }
    val updates = FakeDeliveryUpdates()
    updates.handler = { call, _ ->
        if (call.role == ReportCheckRole.REPORTER && updates.calls.count { it.role == call.role } == 1) {
            ReportUpdateResult.UNDETERMINED
        } else ReportUpdateResult.SAVED
    }
    val service = followUp(requester, updates)
    runBlocking {
        service.process(report, receipt)
        service.process(report, receipt)
    }
    check(requester.count(syntheticReporterId) == 1)
    check(requester.count(syntheticReportedId) == 1)
    val reporterUpdates = updates.calls.filter { it.role == ReportCheckRole.REPORTER }
    check(reporterUpdates.size == 2)
    check(reporterUpdates[0].result == reporterUpdates[1].result)
    check(updates.calls.count { it.role == ReportCheckRole.REPORTED } == 1)

    val conflictRequester = FakeCheckRequester {
        ReportCheckResult(ReportCheckStatus.ACCEPTED, syntheticReporterCheckId)
    }
    val conflictUpdates = FakeDeliveryUpdates()
    conflictUpdates.handler = { _, _ -> ReportUpdateResult.CONFLICT }
    val conflictService = followUp(conflictRequester, conflictUpdates)
    val conflictReceipt = syntheticReceipt(report).copy(
        checks = syntheticReceipt(report).checks.filter { it.role == ReportCheckRole.REPORTER },
    )
    runBlocking {
        conflictService.process(report, conflictReceipt)
        conflictService.process(report, conflictReceipt)
    }
    check(conflictRequester.count(syntheticReporterId) == 1)
    check(conflictUpdates.calls.size == 1) { conflictUpdates.calls }
}

private fun independentFailure() {
    val report = syntheticReport()
    val requester = FakeCheckRequester { uuid ->
        if (uuid == syntheticReporterId) throw IllegalStateException("synthetic controller failure")
        ReportCheckResult(ReportCheckStatus.ACCEPTED, syntheticReportedCheckId)
    }
    val updates = FakeDeliveryUpdates()
    runBlocking { followUp(requester, updates).process(report, syntheticReceipt(report)) }
    check(updates.calls.size == 2)
    check(updates.calls.single { it.role == ReportCheckRole.REPORTER }.result.status ==
        ReportCheckStatus.CONTROLLER_ERROR)
    check(updates.calls.single { it.role == ReportCheckRole.REPORTED }.result.status ==
        ReportCheckStatus.ACCEPTED)
}

private fun nonBlockingScheduling() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        val requester = FakeCheckRequester { uuid ->
            ReportCheckResult(
                ReportCheckStatus.ACCEPTED,
                if (uuid == syntheticReporterId) syntheticReporterCheckId else syntheticReportedCheckId,
            )
        }
        requester.beforeResult = {
            entered.complete(Unit)
            release.await()
        }
        val updates = FakeDeliveryUpdates()
        updates.handler = { _, _ ->
            if (updates.calls.size == 2) done.complete(Unit)
            ReportUpdateResult.SAVED
        }
        val report = syntheticReport()
        followUp(requester, updates, scope = scope).onStored(report, syntheticReceipt(report))
        runBlocking {
            withTimeout(2_000L) { entered.await() }
            check(!release.isCompleted)
            release.complete(Unit)
            withTimeout(2_000L) { done.await() }
        }
    } finally {
        scope.cancel()
    }
}

private fun recordingMarkerBoundary() {
    val report = syntheticReport()
    val calls = AtomicInteger()
    val marker = object : ReportReplayMarker {
        override suspend fun confirmAccepted(report: ReportSubmission): ReportReplayMarkerResult {
            calls.incrementAndGet()
            check(report.recordingId == "synthetic-recording" && report.recordingTick == 10_020L)
            delay(20L)
            return ReportReplayMarkerResult.CONFIRMED
        }
    }
    val requester = FakeCheckRequester {
        ReportCheckResult(ReportCheckStatus.CONTROLLER_ABSENT)
    }
    val service = followUp(requester, FakeDeliveryUpdates(), marker)
    runBlocking {
        (1..8).map { async(Dispatchers.Default) { service.confirmMarker(report) } }.awaitAll()
        check(calls.get() == 1)
        check(service.confirmMarker(report.copy(recordingTick = null, recordingId = null)) == null)
        check(calls.get() == 1)
    }
}

private fun localEndToEndFlow() {
    val report = syntheticReport()
    val reporterResult = ReportCheckResult(ReportCheckStatus.ACCEPTED, syntheticReporterCheckId)
    val reportedResult = ReportCheckResult(ReportCheckStatus.ACCEPTED, syntheticReportedCheckId)
    val states = ConcurrentHashMap<ReportCheckRole, ReportCheckResult>()
    LocalReportServer { request, _ ->
        when (request.method) {
            "POST" -> {
                val reporter = states[ReportCheckRole.REPORTER]
                val reported = states[ReportCheckRole.REPORTED]
                val receipt = syntheticReceipt(
                    report,
                    reporterStatus = reporter?.status ?: ReportCheckStatus.NOT_REQUESTED,
                    reportedStatus = reported?.status ?: ReportCheckStatus.NOT_REQUESTED,
                    reporterCheckId = reporter?.checkId,
                    reportedCheckId = reported?.checkId,
                )
                StubReportReply(200, savedResponseJson(report, receipt))
            }
            "PUT" -> {
                val role = if (request.path.contains("/reporter/")) {
                    ReportCheckRole.REPORTER
                } else {
                    ReportCheckRole.REPORTED
                }
                val result = if (role == ReportCheckRole.REPORTER) reporterResult else reportedResult
                states[role] = result
                val player = if (role == ReportCheckRole.REPORTER) syntheticReporterId else syntheticReportedId
                StubReportReply(200, updateResponseJson(role, player, result))
            }
            else -> StubReportReply(405)
        }
    }.use { server ->
        val client = ReportHttpClient(
            syntheticConfig(server.url),
            retryPolicy = ReportRetryPolicy(attempts = 3, initialDelayMillis = 1L),
        )
        val requester = FakeCheckRequester { uuid ->
            if (uuid == syntheticReporterId) reporterResult else reportedResult
        }
        val service = followUp(requester, client)
        val first = runBlocking { client.deliver(report) }
        val firstReceipt = (first as? ReportDeliveryResult.Stored)?.receipt
        check(first is ReportDeliveryResult.Stored && firstReceipt != null) { first }
        runBlocking { service.process(report, firstReceipt) }
        val second = runBlocking { client.deliver(report) }
        val secondReceipt = (second as? ReportDeliveryResult.Stored)?.receipt
        check(second is ReportDeliveryResult.Stored && secondReceipt != null) { second }
        check(secondReceipt.checks.all { it.deliveryStatus == ReportCheckStatus.ACCEPTED })
        runBlocking { service.process(report, secondReceipt) }

        check(requester.count(syntheticReporterId) == 1)
        check(requester.count(syntheticReportedId) == 1)
        check(server.requests.count { it.method == "POST" } == 2)
        check(server.requests.count { it.method == "PUT" } == 2)
        check(server.requests.size == 4) { server.requests }
        check(server.errors.isEmpty()) { server.errors }
    }
}
