package dev.svocraft.test

import com.miofeather.neoplay.util.flashback.FlashbackOutputResult
import com.miofeather.neoplay.util.flashback.FlashbackOutputStatus
import org.slf4j.LoggerFactory
import ru.lavafrai.svogame.gameMod.common.replay.ReportArchiveClient
import ru.lavafrai.svogame.gameMod.common.replay.ReportArchiveUpload
import ru.lavafrai.svogame.gameMod.common.replay.ReportArchiveWorker
import ru.lavafrai.svogame.shared.models.configs.ReportArchiveSettings
import ru.lavafrai.svogame.shared.models.report.ReportArchiveUploadResult
import ru.lavafrai.svogame.shared.models.report.ReportRecorderAccess
import ru.lavafrai.svogame.shared.models.report.ReportRecordingCapture
import ru.lavafrai.svogame.shared.models.report.ReportRecordingExport
import ru.lavafrai.svogame.shared.models.report.ReportRecordingRequest
import ru.lavafrai.svogame.shared.models.report.ReportRecordingResponse
import ru.lavafrai.svogame.shared.models.report.ReportRecordingSession
import ru.lavafrai.svogame.shared.models.report.ReportRecordingStatus
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

private val defectRecordingId: UUID = UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff")
private val defectSource: Path = Path.of(
    "F:/projects/svocraft/mods&plugins&launcher&server/Neoplay/stage-4a-artifacts/recording-proof/Neoplay-Stage4a-Long.zip",
)

private class DefectClient : ReportArchiveClient {
    val events = CopyOnWriteArrayList<String>()
    val uploads = CopyOnWriteArrayList<ReportArchiveUpload>()
    override suspend fun processing(reportId: UUID): ReportArchiveUploadResult {
        events += "processing"
        return ReportArchiveUploadResult.SAVED
    }
    override suspend fun unavailable(reportId: UUID, reason: String): ReportArchiveUploadResult {
        events += "unavailable"
        return ReportArchiveUploadResult.SAVED
    }
    override suspend fun failed(reportId: UUID, reason: String): ReportArchiveUploadResult {
        events += "failed"
        return ReportArchiveUploadResult.SAVED
    }
    override suspend fun upload(archive: ReportArchiveUpload): ReportArchiveUploadResult {
        events += "upload"
        uploads += archive
        return ReportArchiveUploadResult.SAVED
    }
}

private fun defectSettings(directory: Path, timeout: Long = 1L, queue: Int = 1) = ReportArchiveSettings(
    enabled = true,
    backendBaseUrl = "http://127.0.0.1",
    backendToken = "synthetic-game-token",
    workDir = directory.toString(),
    queueCapacity = queue,
    exportTimeoutSeconds = timeout,
    uploadTimeoutSeconds = 2L,
    uploadAttempts = 1,
    captureRetentionSeconds = 600L,
    maxCaptures = 2,
    recordingsDir = defectSource.parent.toString(),
)

private fun defectExport(reportId: UUID, output: CompletableFuture<*>): ReportRecordingExport {
    val request = ReportRecordingRequest(
        requestId = reportId.toString(),
        reportId = reportId.toString(),
        matchId = syntheticMatchId.toString(),
        recordingId = defectRecordingId.toString(),
        tick = 100L,
    )
    return ReportRecordingExport(
        request = request,
        capture = ReportRecordingCapture(reportId.toString(), defectRecordingId, 100L),
        output = output,
        result = CompletableFuture(),
        markerStatus = ReportRecordingStatus.MARKED,
    )
}

private fun defectSavedOutput(): CompletableFuture<FlashbackOutputResult> =
    CompletableFuture.completedFuture(
        FlashbackOutputResult(
            defectRecordingId,
            FlashbackOutputStatus.SAVED,
            defectSource,
            Files.size(defectSource),
            null,
        )
    )

private fun longMatchDefect() = withWorkerDirectory { directory ->
    val client = DefectClient()
    val worker = ReportArchiveWorker(defectSettings(directory), LoggerFactory.getLogger("FollowupDefect"), client)
    try {
        val output = CompletableFuture<Any>()
        val export = defectExport(syntheticReportId, output)
        worker.submit(export)
        Thread.sleep(1_200L)
        val eventsBeforeStop = client.events.toList()
        val completedBeforeStop = export.result.isDone
        output.complete(
            FlashbackOutputResult(
                defectRecordingId,
                FlashbackOutputStatus.SAVED,
                defectSource,
                Files.size(defectSource),
                null,
            )
        )
        val final = export.result.get(10L, TimeUnit.SECONDS)
        check(eventsBeforeStop.isEmpty()) { "Worker started PROCESSING while match was active: $eventsBeforeStop" }
        check(!completedBeforeStop) { "Export reached ${export.result.join().status} before stop" }
        check(final.status == ReportRecordingStatus.READY) { final }
        check(client.uploads.size == 1)
    } finally {
        worker.close()
    }
}

private fun burstDefect() = withWorkerDirectory { directory ->
    val client = DefectClient()
    val worker = ReportArchiveWorker(defectSettings(directory), LoggerFactory.getLogger("FollowupDefect"), client)
    try {
        val outputs = List(6) { CompletableFuture<Any>() }
        val exports = outputs.mapIndexed { index, output ->
            defectExport(UUID(0L, index + 1L), output)
        }
        exports.forEach(worker::submit)
        val rejectedDuringBurst = exports.any {
            it.result.isDone && it.result.join().status == ReportRecordingStatus.FAILED
        }
        outputs.forEach { output ->
            output.complete(
                FlashbackOutputResult(defectRecordingId, FlashbackOutputStatus.SAVED, defectSource, Files.size(defectSource), null),
            )
        }
        val statuses = exports.map { it.result.get(15L, TimeUnit.SECONDS).status }
        check(!rejectedDuringBurst) { "Accepted export was rejected during stop burst" }
        check(statuses.all { it == ReportRecordingStatus.READY }) { statuses }
        check(client.uploads.size == exports.size) { client.uploads }
        check(client.uploads.map { it.reportId.toString() }.toSet() == exports.map { it.request.reportId }.toSet())
        check(client.uploads.all { it.recordTick == 100L })
        check(client.uploads.map { it.path }.toSet().size == exports.size)
    } finally {
        worker.close()
    }
}

private class DefectRecorder : ReportRecorderAccess {
    val captures = CopyOnWriteArrayList<String>()
    val marks = CopyOnWriteArrayList<ReportRecordingCapture>()
    override fun capture(reportId: String): ReportRecordingCapture {
        captures += reportId
        return ReportRecordingCapture(reportId, defectRecordingId, 100L)
    }
    override fun mark(capture: ReportRecordingCapture): ReportRecordingStatus {
        marks += capture
        return ReportRecordingStatus.MARKED
    }
    override fun output(capture: ReportRecordingCapture): CompletableFuture<*> = CompletableFuture.completedFuture(null)
}

private fun capacityDefect() {
    val now = Instant.parse("2027-01-01T12:00:00.123456Z")
    val session = ReportRecordingSession(clock = { now }, maxCaptures = 2)
    val recorder = DefectRecorder()
    session.start("match-$syntheticMatchId", recorder)
    fun request(id: Long) = ReportRecordingRequest(
        requestId = UUID(0L, id).toString(),
        reportId = UUID(0L, id).toString(),
        matchId = syntheticMatchId.toString(),
        submittedAt = now.toString(),
        recordingId = defectRecordingId.toString(),
        tick = 100L,
    )
    for (id in 1L..2L) {
        val request = request(id)
        check(session.capture(request).status == ReportRecordingStatus.CAPTURED)
        check(session.mark(request).status == ReportRecordingStatus.MARKED)
        val export = session.prepareExport(request).export!!
        export.result.complete(
            ReportRecordingResponse(
                request.requestId,
                request.reportId,
                request.matchId,
                ReportRecordingStatus.READY,
                defectRecordingId.toString(),
                100L,
            )
        )
    }
    check(session.capture(request(3L)).status == ReportRecordingStatus.CAPTURED) {
        "Completed READY captures permanently exhausted maxCaptures"
    }
}

private fun stopTimeoutAndLateDefect() = withWorkerDirectory { directory ->
    val client = DefectClient()
    val worker = ReportArchiveWorker(defectSettings(directory), LoggerFactory.getLogger("FollowupDefect"), client)
    try {
        val output = CompletableFuture<Any>()
        val timed = defectExport(UUID(0L, 11L), output)
        worker.submit(timed)
        worker.onRecordingStop(syntheticMatchId.toString())
        worker.onRecordingStop(syntheticMatchId.toString()) // Repeated stop must not duplicate save/callback.
        Thread.sleep(1_200L)
        check(timed.result.join().status == ReportRecordingStatus.FAILED) { timed.result.join() }
        output.complete(
            FlashbackOutputResult(defectRecordingId, FlashbackOutputStatus.SAVED, defectSource, Files.size(defectSource), null),
        )
        Thread.sleep(100L)
        check(timed.result.join().status == ReportRecordingStatus.FAILED)
        check(client.uploads.isEmpty())

        val late = defectExport(UUID(0L, 12L), defectSavedOutput())
        worker.submit(late)
        check(late.result.get(10L, TimeUnit.SECONDS).status == ReportRecordingStatus.READY)
        check(client.uploads.size == 1)
    } finally {
        worker.close()
    }
}

private fun repeatedStopTimeoutDefect() = withWorkerDirectory { directory ->
    val client = DefectClient()
    val worker = ReportArchiveWorker(defectSettings(directory), LoggerFactory.getLogger("FollowupDefect"), client)
    try {
        val output = CompletableFuture<Any>()
        val export = defectExport(UUID(0L, 10L), output)
        worker.submit(export)
        worker.onRecordingStop(syntheticMatchId.toString())
        Thread.sleep(800L)
        worker.onRecordingStop(syntheticMatchId.toString())
        Thread.sleep(500L)
        check(export.result.isDone) { "Repeated stop extended the original close timeout" }
        check(export.result.join().status == ReportRecordingStatus.FAILED) { export.result.join() }
        check(client.uploads.isEmpty())
    } finally {
        worker.close()
    }
}

private fun sequentialMatchesDefect() {
    val now = Instant.parse("2027-01-01T12:00:00.123456Z")
    val session = ReportRecordingSession(clock = { now }, maxCaptures = 2)
    var nextId = 1L
    var latestRequest: ReportRecordingRequest? = null
    var lastRecorder: DefectRecorder? = null
    fun request(matchId: UUID): ReportRecordingRequest {
        val id = nextId++
        return ReportRecordingRequest(
            requestId = UUID(0L, id).toString(),
            reportId = UUID(0L, id).toString(),
            matchId = matchId.toString(),
            submittedAt = now.toString(),
            recordingId = defectRecordingId.toString(),
            tick = 100L,
        )
    }
    for (matchIndex in 1L..3L) {
        val matchId = UUID(0L, 100L + matchIndex)
        val recorder = DefectRecorder()
        lastRecorder = recorder
        session.start("match-$matchId", recorder)
        repeat(2) {
            val request = request(matchId)
            latestRequest = request
            check(session.capture(request).status == ReportRecordingStatus.CAPTURED)
            check(session.mark(request).status == ReportRecordingStatus.MARKED)
            val export = session.prepareExport(request).export!!
            export.result.complete(
                ReportRecordingResponse(
                    request.requestId,
                    request.reportId,
                    request.matchId,
                    ReportRecordingStatus.READY,
                    defectRecordingId.toString(),
                    100L,
                )
            )
        }
    }
    val (active, history) = session.stateCounts()
    check(active <= 2 && history <= 2) { "active=$active history=$history" }
    val first = latestRequest!!
    val marksBefore = lastRecorder!!.marks.size
    val capturesBefore = lastRecorder.captures.size
    check(session.lookup(first).status == ReportRecordingStatus.CAPTURED)
    check(session.mark(first).status == ReportRecordingStatus.ALREADY_MARKED)
    check(lastRecorder.marks.size == marksBefore && lastRecorder.captures.size == capturesBefore)
    session.stop()
    session.stop()
}

private fun manyCompletedDefect() {
    val now = Instant.parse("2027-01-01T12:00:00.123456Z")
    val session = ReportRecordingSession(clock = { now }, maxCaptures = 256)
    val recorder = DefectRecorder()
    session.start("match-$syntheticMatchId", recorder)
    fun request(id: Long) = ReportRecordingRequest(
        requestId = UUID(0L, id).toString(),
        reportId = UUID(0L, id).toString(),
        matchId = syntheticMatchId.toString(),
        submittedAt = now.toString(),
        recordingId = defectRecordingId.toString(),
        tick = 100L,
    )
    for (id in 1L..300L) {
        val request = request(id)
        check(session.capture(request).status == ReportRecordingStatus.CAPTURED) { "capture $id failed" }
        check(session.mark(request).status == ReportRecordingStatus.MARKED)
        val export = session.prepareExport(request).export!!
        export.result.complete(
            ReportRecordingResponse(
                request.requestId,
                request.reportId,
                request.matchId,
                ReportRecordingStatus.READY,
                defectRecordingId.toString(),
                100L,
            )
        )
    }
    val (active, history) = session.stateCounts()
    check(active <= 256 && history <= 256) { "active=$active history=$history" }
    check(session.capture(request(301L)).status == ReportRecordingStatus.CAPTURED)
}

private fun abandonReleasesDefect() {
    val now = Instant.parse("2027-01-01T12:00:00.123456Z")
    val session = ReportRecordingSession(clock = { now }, maxCaptures = 1)
    val recorder = DefectRecorder()
    session.start("match-$syntheticMatchId", recorder)
    fun request(id: Long) = ReportRecordingRequest(
        requestId = UUID(0L, id).toString(),
        reportId = UUID(0L, id).toString(),
        matchId = syntheticMatchId.toString(),
        submittedAt = now.toString(),
        recordingId = defectRecordingId.toString(),
        tick = 100L,
    )
    val first = request(1L)
    check(session.capture(first).status == ReportRecordingStatus.CAPTURED)
    check(session.mark(first).status == ReportRecordingStatus.MARKED)
    check(session.abandon(first, ReportRecordingStatus.FAILED).status == ReportRecordingStatus.FAILED)
    check(session.stateCounts() == (0 to 1)) { session.stateCounts() }
    check(session.capture(request(2L)).status == ReportRecordingStatus.CAPTURED)
    check(session.mark(first).status == ReportRecordingStatus.FAILED)
    check(recorder.marks.size == 1) // History repeat never marks the current recorder again.
}

internal fun testReportFollowupDefects() {
    val defects = CopyOnWriteArrayList<String>()
    for ((name, test) in listOf(
        "long-match" to ::longMatchDefect,
        "stop-burst" to ::burstDefect,
        "completed-capacity" to ::capacityDefect,
        "stop-timeout-and-late" to ::stopTimeoutAndLateDefect,
        "repeated-stop-timeout" to ::repeatedStopTimeoutDefect,
        "sequential-matches" to ::sequentialMatchesDefect,
        "many-completed" to ::manyCompletedDefect,
        "abandon-releases" to ::abandonReleasesDefect,
    )) {
        runCatching { test() }.onFailure { defects += "$name: ${it.message}" }
    }
    check(defects.isEmpty()) { defects.joinToString(" | ") }
    println("PASS long-match waiting, stop burst backpressure and completed capture reuse")
}
