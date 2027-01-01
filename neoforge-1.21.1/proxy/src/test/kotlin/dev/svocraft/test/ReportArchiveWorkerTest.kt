package dev.svocraft.test

import com.miofeather.neoplay.util.flashback.FlashbackOutputResult
import com.miofeather.neoplay.util.flashback.FlashbackOutputStatus
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.slf4j.LoggerFactory
import ru.lavafrai.svogame.gameMod.common.replay.ReportArchiveClient
import ru.lavafrai.svogame.gameMod.common.replay.ReportArchiveUpload
import ru.lavafrai.svogame.gameMod.common.replay.ReportFlashbackExporter
import ru.lavafrai.svogame.gameMod.common.replay.ReportArchiveWorker
import ru.lavafrai.svogame.gameMod.common.replay.sha256File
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
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile

private val workerRecordingId: UUID = UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff")
private val workerOtherReportId: UUID = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
private val workerSource: Path = Path.of(
    "F:/projects/svocraft/mods&plugins&launcher&server/Neoplay/stage-4a-artifacts/recording-proof/Neoplay-Stage4a-Long.zip",
)

private class ScriptedArchiveClient : ReportArchiveClient {
    val events = CopyOnWriteArrayList<String>()
    val uploads = CopyOnWriteArrayList<ReportArchiveUpload>()
    val processingJournalStages = CopyOnWriteArrayList<String?>()
    @Volatile var processingResult = ReportArchiveUploadResult.SAVED
    @Volatile var unavailableResult = ReportArchiveUploadResult.SAVED
    @Volatile var failedResult = ReportArchiveUploadResult.SAVED
    @Volatile var uploadResult = ReportArchiveUploadResult.SAVED
    @Volatile var onProcessing: (() -> ReportArchiveUploadResult)? = null
    @Volatile var onUnavailable: ((String) -> ReportArchiveUploadResult)? = null
    @Volatile var onFailed: ((String) -> ReportArchiveUploadResult)? = null
    @Volatile var onUpload: ((ReportArchiveUpload) -> ReportArchiveUploadResult)? = null
    @Volatile var onUploadStarted: (() -> Unit)? = null

    override suspend fun processing(reportId: UUID): ReportArchiveUploadResult {
        events += "processing"
        return onProcessing?.invoke() ?: processingResult
    }

    override suspend fun unavailable(reportId: UUID, reason: String): ReportArchiveUploadResult {
        events += "unavailable"
        return onUnavailable?.invoke(reason) ?: unavailableResult
    }

    override suspend fun failed(reportId: UUID, reason: String): ReportArchiveUploadResult {
        events += "failed"
        return onFailed?.invoke(reason) ?: failedResult
    }

    override suspend fun upload(archive: ReportArchiveUpload): ReportArchiveUploadResult {
        events += "upload"
        uploads += archive
        onUploadStarted?.invoke()
        return onUpload?.invoke(archive) ?: uploadResult
    }
}

private class FakeArchiveClient : ReportArchiveClient {
    val events = CopyOnWriteArrayList<String>()
    val uploads = CopyOnWriteArrayList<ReportArchiveUpload>()
    var uploadResult = ReportArchiveUploadResult.SAVED
    var statusResult = ReportArchiveUploadResult.SAVED

    override suspend fun processing(reportId: UUID): ReportArchiveUploadResult {
        events += "processing"
        return statusResult
    }

    override suspend fun unavailable(reportId: UUID, reason: String): ReportArchiveUploadResult {
        events += "unavailable"
        return statusResult
    }

    override suspend fun failed(reportId: UUID, reason: String): ReportArchiveUploadResult {
        events += "failed"
        return statusResult
    }

    override suspend fun upload(archive: ReportArchiveUpload): ReportArchiveUploadResult {
        events += "upload"
        uploads += archive
        return uploadResult
    }
}

private fun workerSettings(
    directory: Path,
    enabled: Boolean = true,
    queue: Int = 2,
    uploadAttempts: Int = 1,
    recoveryEnabled: Boolean = true,
) = ReportArchiveSettings(
    enabled = enabled,
    backendBaseUrl = "http://127.0.0.1",
    backendToken = "synthetic-game-token",
    workDir = directory.toString(),
    queueCapacity = queue,
    exportTimeoutSeconds = 5L,
    uploadTimeoutSeconds = 5L,
    uploadAttempts = uploadAttempts,
    captureRetentionSeconds = 600L,
    maxCaptures = 16,
    recordingsDir = workerSource.parent.toString(),
    recoveryEnabled = recoveryEnabled,
)

private fun workerExport(
    reportId: UUID = syntheticReportId,
    tick: Long = 6_000L,
    output: CompletableFuture<*>,
) = ReportRecordingExport(
    request = ReportRecordingRequest(
        requestId = reportId.toString(),
        reportId = reportId.toString(),
        matchId = syntheticMatchId.toString(),
        recordingId = workerRecordingId.toString(),
        tick = tick,
    ),
    capture = ReportRecordingCapture(reportId.toString(), workerRecordingId, tick),
    output = output,
    result = CompletableFuture(),
    markerStatus = ReportRecordingStatus.MARKED,
)

private fun savedOutput(source: Path = workerSource, status: FlashbackOutputStatus = FlashbackOutputStatus.SAVED) =
    CompletableFuture.completedFuture(
        FlashbackOutputResult(
            workerRecordingId,
            status,
            if (status == FlashbackOutputStatus.SAVED) source else null,
            if (status == FlashbackOutputStatus.SAVED) Files.size(source) else 0L,
            null,
        )
    )

private fun awaitWorkerResult(export: ReportRecordingExport): ReportRecordingResponse =
    export.result.get(30L, TimeUnit.SECONDS)

private fun awaitWorkerCondition(description: String, condition: () -> Boolean) {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10L)
    while (!condition()) {
        check(System.nanoTime() < deadline) { "Timed out: $description" }
        Thread.sleep(10L)
    }
}

internal fun withWorkerDirectory(block: (Path) -> Unit) {
    val directory = Files.createTempDirectory(
        Path.of("C:/Users/baechka/AppData/Local/Temp/opencode"),
        "report-worker-",
    )
    try {
        block(directory)
    } finally {
        if (Files.exists(directory)) {
            Files.walk(directory).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }
}

internal fun testReportArchiveWorker() {
    exportBoundariesAndReuse()
    outputAndExportFailures()
    queueOverload()
    sessionExportState()
    unconfirmedRetention()
    recoveryJournalAndRestart()
    recoveryOrderingAndValidation()
    recoveryFragmentReuseAndQuarantine()
    recoveryLegacyAndCorruptJournals()
    recoveryRetriesAndConflicts()
    recoveryLocksAndDuplicates()
    recoveryStopPhases()
    recoveryMultipleReportsSameTick()
    println("PASS archive exporter boundaries, reuse, output failures, queue, session and automatic recovery")
}

private fun exportBoundariesAndReuse() = withWorkerDirectory { directory ->
    val sourceHash = sha256File(workerSource)
    val client = FakeArchiveClient()
    val worker = ReportArchiveWorker(workerSettings(directory), LoggerFactory.getLogger("ReportArchiveWorkerTest"), client)
    try {
        val first = workerExport(tick = 6_000L, output = savedOutput())
        val second = workerExport(reportId = workerOtherReportId, tick = 6_000L, output = savedOutput())
        val pending = CompletableFuture<Any>()
        val third = workerExport(
            reportId = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd"),
            tick = 6_001L,
            output = pending,
        )
        worker.submit(first)
        worker.submit(second)
        worker.submit(third)
        Thread.sleep(50L)
        pending.complete(
            FlashbackOutputResult(
                workerRecordingId,
                FlashbackOutputStatus.SAVED,
                workerSource,
                Files.size(workerSource),
                null,
            )
        )
        check(awaitWorkerResult(first).status == ReportRecordingStatus.READY)
        check(awaitWorkerResult(second).status == ReportRecordingStatus.READY)
        check(awaitWorkerResult(third).status == ReportRecordingStatus.READY)
        check(client.uploads.size == 3)
        val firstPath = client.uploads[0].path
        val secondPath = client.uploads[1].path
        val thirdPath = client.uploads[2].path
        check(firstPath != secondPath && firstPath != thirdPath && secondPath != thirdPath)
        checkFragment(firstPath, expectedTicks = 2_402L, markerTick = 2_400L, reportId = syntheticReportId)
        checkFragment(secondPath, expectedTicks = 2_402L, markerTick = 2_400L, reportId = workerOtherReportId)
        checkFragment(
            thirdPath,
            expectedTicks = 2_401L,
            markerTick = 2_400L,
            reportId = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd"),
        )
        check(client.uploads.all { it.sha256 == sha256File(it.path) && it.sizeBytes == Files.size(it.path) })
        check(sha256File(workerSource) == sourceHash)
        worker.submit(first)
        check(client.uploads.size == 3)

        // Remove the confirmed journal to exercise reuse of the verified local fragment itself.
        Files.deleteIfExists(directory.resolve("recovery").resolve("${syntheticReportId}.json"))
        val reuseClient = FakeArchiveClient()
        val reuseWorker = ReportArchiveWorker(
            workerSettings(directory),
            LoggerFactory.getLogger("ReportArchiveWorkerTest"),
            reuseClient,
            ReportFlashbackExporter { _, _, _, _ -> error("Verified fragment must not be exported again") },
        )
        try {
            val repeated = workerExport(tick = 6_000L, output = savedOutput())
            reuseWorker.submit(repeated)
            val repeatedResult = awaitWorkerResult(repeated)
            check(repeatedResult.status == ReportRecordingStatus.READY) { repeatedResult }
            check(reuseClient.uploads.size == 1)
            check(reuseClient.uploads.single().sha256 == client.uploads[0].sha256)
        } finally {
            reuseWorker.close()
        }
    } finally {
        worker.close()
    }
}

private fun checkFragment(path: Path, expectedTicks: Long, markerTick: Long, reportId: UUID) {
    checkFragmentIntegrity(path, expectedTicks, markerTick, reportId)
}

private fun checkFragmentIntegrity(path: Path, expectedTicks: Long, markerTick: Long, reportId: UUID) {
    ZipFile(path.toFile()).use { zip ->
        val metadata = Json.parseToJsonElement(
            zip.getInputStream(zip.getEntry("metadata.json")).readBytes().toString(Charsets.UTF_8),
        ).jsonObject
        check(metadata["total_ticks"]?.jsonPrimitive?.long == expectedTicks) { metadata }
        val marker = metadata["markers"]?.jsonObject?.get(markerTick.toString())?.jsonObject
        check(marker?.get("description")?.jsonPrimitive?.content == reportId.toString()) { metadata }
        val buffer = ByteArray(1024 * 1024)
        for (entry in zip.entries()) {
            if (entry.isDirectory) continue
            zip.getInputStream(entry).use { input ->
                while (input.read(buffer) >= 0) {
                    // Reading every entry forces ZIP CRC validation.
                }
            }
        }
    }
}

private fun outputAndExportFailures() = withWorkerDirectory { directory ->
    val client = FakeArchiveClient()
    val worker = ReportArchiveWorker(workerSettings(directory), LoggerFactory.getLogger("ReportArchiveWorkerTest"), client)
    try {
        val noFlashback = workerExport(output = savedOutput(status = FlashbackOutputStatus.NO_FLASHBACK))
        worker.submit(noFlashback)
        check(awaitWorkerResult(noFlashback).status == ReportRecordingStatus.UNAVAILABLE)
        val cancelled = workerExport(
            reportId = UUID.fromString("abababab-abab-4aba-8aba-abababababab"),
            output = savedOutput(status = FlashbackOutputStatus.CANCELLED),
        )
        worker.submit(cancelled)
        check(awaitWorkerResult(cancelled).status == ReportRecordingStatus.UNAVAILABLE)
        val failedOutput = workerExport(reportId = workerOtherReportId, output = savedOutput(status = FlashbackOutputStatus.FAILED))
        worker.submit(failedOutput)
        check(awaitWorkerResult(failedOutput).status == ReportRecordingStatus.FAILED)

        val emptyPath = Files.createFile(directory.resolve("empty.zip"))
        val emptyOutput = CompletableFuture.completedFuture(
            FlashbackOutputResult(workerRecordingId, FlashbackOutputStatus.SAVED, emptyPath, 0L, null),
        )
        val empty = workerExport(
            reportId = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd"),
            output = emptyOutput,
        )
        worker.submit(empty)
        check(awaitWorkerResult(empty).status == ReportRecordingStatus.UNAVAILABLE)

        val exportFailure = workerExport(
            reportId = UUID.fromString("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee"),
            output = savedOutput(),
        )
        val failingWorker = ReportArchiveWorker(
            workerSettings(directory.resolve("failure")),
            LoggerFactory.getLogger("ReportArchiveWorkerTest"),
            client,
            ReportFlashbackExporter { _, _, _, _ -> throw java.io.IOException("synthetic export failure") },
        )
        try {
            failingWorker.submit(exportFailure)
            check(awaitWorkerResult(exportFailure).status == ReportRecordingStatus.FAILED)
        } finally {
            failingWorker.close()
        }
        check(client.events.contains("unavailable") && client.events.contains("failed"))
        check(client.uploads.isEmpty())
    } finally {
        worker.close()
    }

    val disabledClient = FakeArchiveClient()
    val disabled = ReportArchiveWorker(
        workerSettings(directory.resolve("disabled"), enabled = false),
        LoggerFactory.getLogger("ReportArchiveWorkerTest"),
        disabledClient,
    )
    try {
        val export = workerExport(output = savedOutput())
        disabled.submit(export)
        check(awaitWorkerResult(export).status == ReportRecordingStatus.UNAVAILABLE)
        check(disabledClient.uploads.isEmpty())
    } finally {
        disabled.close()
    }
}

private fun queueOverload() = withWorkerDirectory { directory ->
    val client = FakeArchiveClient()
    val worker = ReportArchiveWorker(workerSettings(directory, queue = 1), LoggerFactory.getLogger("ReportArchiveWorkerTest"), client)
    try {
        val firstOutput = CompletableFuture<Any>()
        val secondOutput = CompletableFuture<Any>()
        val first = workerExport(output = firstOutput)
        val second = workerExport(reportId = workerOtherReportId, output = secondOutput)
        val third = workerExport(
            reportId = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd"),
            output = savedOutput(),
        )
        worker.submit(first)
        worker.submit(second)
        worker.submit(third)
        val rejected = third.result.isDone && third.result.join().status == ReportRecordingStatus.FAILED
        check(!rejected) { "Accepted export was lost when the ready queue filled" }
        firstOutput.complete(
            FlashbackOutputResult(workerRecordingId, FlashbackOutputStatus.SAVED, workerSource, Files.size(workerSource), null),
        )
        secondOutput.complete(
            FlashbackOutputResult(workerRecordingId, FlashbackOutputStatus.SAVED, workerSource, Files.size(workerSource), null),
        )
        check(awaitWorkerResult(first).status == ReportRecordingStatus.READY)
        check(awaitWorkerResult(second).status == ReportRecordingStatus.READY)
        check(awaitWorkerResult(third).status == ReportRecordingStatus.READY)
        check(client.uploads.size == 3)
    } finally {
        worker.close()
    }
}

private class WorkerRecorder(
    private val output: CompletableFuture<*>,
) : ReportRecorderAccess {
    val captures = CopyOnWriteArrayList<String>()
    val marks = CopyOnWriteArrayList<ReportRecordingCapture>()
    val outputs = AtomicInteger()

    override fun capture(reportId: String): ReportRecordingCapture {
        captures += reportId
        return ReportRecordingCapture(reportId, workerRecordingId, 100L)
    }

    override fun mark(capture: ReportRecordingCapture): ReportRecordingStatus {
        marks += capture
        return ReportRecordingStatus.MARKED
    }

    override fun output(capture: ReportRecordingCapture): CompletableFuture<*> {
        outputs.incrementAndGet()
        return output
    }
}

private fun sessionExportState() {
    var now = Instant.parse("2027-01-01T12:00:00.123456Z")
    val session = ReportRecordingSession(clock = { now }, retention = Duration.ofSeconds(10L), maxCaptures = 1)
    val recorder = WorkerRecorder(savedOutput())
    val request = ReportRecordingRequest(
        requestId = syntheticReportId.toString(),
        reportId = syntheticReportId.toString(),
        matchId = syntheticMatchId.toString(),
        submittedAt = now.toString(),
        recordingId = workerRecordingId.toString(),
        tick = 100L,
    )
    session.start("match-$syntheticMatchId", recorder)
    check(session.capture(request).status == ReportRecordingStatus.CAPTURED)
    check(recorder.outputs.get() == 1)
    check(session.prepareExport(request).response.status == ReportRecordingStatus.REJECTED)
    check(session.mark(request).status == ReportRecordingStatus.MARKED)
    val preparation = session.prepareExport(request)
    val export = preparation.export
    check(preparation.response.status == ReportRecordingStatus.PENDING && export != null)
    check(session.prepareExport(request).export === export)

    val otherMatch = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
    val nextRecorder = WorkerRecorder(savedOutput())
    session.stop()
    session.start("match-$otherMatch", nextRecorder)
    check(session.mark(request).status == ReportRecordingStatus.SOURCE_CLOSED)
    check(nextRecorder.marks.isEmpty() && nextRecorder.captures.isEmpty())
    check(session.prepareExport(request).export === export)
    check(session.lookup(request.copy(lookup = true, submittedAt = null)).status == ReportRecordingStatus.CAPTURED)
    check(nextRecorder.outputs.get() == 0)

    val otherRequest = request.copy(
        requestId = workerOtherReportId.toString(),
        reportId = workerOtherReportId.toString(),
        matchId = otherMatch.toString(),
        submittedAt = now.toString(),
    )
    check(session.capture(otherRequest).status == ReportRecordingStatus.UNAVAILABLE) // maxCaptures with pending export.
    export.result.complete(
        ReportRecordingResponse(
            request.requestId,
            request.reportId,
            request.matchId,
            ReportRecordingStatus.READY,
            workerRecordingId.toString(),
            100L,
        )
    )
    check(session.prepareExport(request).response.status == ReportRecordingStatus.READY)
    now = now.plusSeconds(11L)
    check(session.lookup(request.copy(lookup = true, submittedAt = null)).status == ReportRecordingStatus.CAPTURED)
}

private fun unconfirmedRetention() {
    var now = Instant.parse("2027-01-01T12:00:00.123456Z")
    val session = ReportRecordingSession(clock = { now }, retention = Duration.ofSeconds(10L), maxCaptures = 2)
    val recorder = WorkerRecorder(savedOutput())
    val request = ReportRecordingRequest(
        requestId = syntheticReportId.toString(),
        reportId = syntheticReportId.toString(),
        matchId = syntheticMatchId.toString(),
        submittedAt = now.toString(),
        recordingId = workerRecordingId.toString(),
        tick = 100L,
    )
    session.start("match-$syntheticMatchId", recorder)
    check(session.capture(request).status == ReportRecordingStatus.CAPTURED)
    now = now.plusSeconds(11L)
    check(session.lookup(request.copy(lookup = true, submittedAt = null)).status == ReportRecordingStatus.UNAVAILABLE)
    check(session.capture(request).status == ReportRecordingStatus.UNAVAILABLE)
    check(recorder.captures.size == 1) // Expiry never creates a replacement position at a later tick.
}

private fun journalFile(directory: Path, reportId: UUID): Path =
    directory.resolve("recovery").resolve("$reportId.json")

private fun finalZipFile(directory: Path, reportId: UUID): Path =
    directory.resolve(workerRecordingId.toString()).resolve("$reportId.zip")

private fun sidecarFile(directory: Path, reportId: UUID): Path =
    directory.resolve(workerRecordingId.toString()).resolve("$reportId.zip.json")

private fun readJournalObject(directory: Path, reportId: UUID): JsonObject =
    Json.parseToJsonElement(Files.readString(journalFile(directory, reportId))).jsonObject

private fun journalStage(directory: Path, reportId: UUID): String? =
    readJournalObject(directory, reportId)["stage"]?.jsonPrimitive?.content

private fun updateJournalObject(directory: Path, reportId: UUID, update: (MutableMap<String, JsonElement>) -> Unit) {
    val path = journalFile(directory, reportId)
    val fields = readJournalObject(directory, reportId).toMutableMap()
    update(fields)
    Files.writeString(path, JsonObject(fields).toString())
}

private fun writeJournal(
    directory: Path,
    reportId: UUID,
    stage: String = "WAITING_SOURCE",
    requestId: UUID = reportId,
    matchId: UUID = syntheticMatchId,
    recordingId: UUID = workerRecordingId,
    recordTick: Long = 100L,
    extra: Map<String, JsonElement> = emptyMap(),
) {
    Files.createDirectories(directory.resolve("recovery"))
    val fields = linkedMapOf<String, JsonElement>(
        "schemaVersion" to JsonPrimitive(1),
        "reportId" to JsonPrimitive(reportId.toString()),
        "requestId" to JsonPrimitive(requestId.toString()),
        "matchId" to JsonPrimitive(matchId.toString()),
        "recordingId" to JsonPrimitive(recordingId.toString()),
        "recordTick" to JsonPrimitive(recordTick),
        "stage" to JsonPrimitive(stage),
        "createdAt" to JsonPrimitive("2027-01-01T12:00:00Z"),
        "updatedAt" to JsonPrimitive("2027-01-01T12:00:00Z"),
    )
    fields.putAll(extra)
    Files.writeString(journalFile(directory, reportId), JsonObject(fields).toString())
}

private fun awaitEvent(client: ScriptedArchiveClient, event: String) {
    awaitWorkerCondition("client event $event") { client.events.contains(event) }
}

private fun recoveryJournalAndRestart() = withWorkerDirectory { directory ->
    val sourceHash = sha256File(workerSource)
    val firstClient = ScriptedArchiveClient().apply {
        processingResult = ReportArchiveUploadResult.SAVED
        uploadResult = ReportArchiveUploadResult.UNDETERMINED
    }
    val firstWorker = ReportArchiveWorker(workerSettings(directory), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), firstClient)
    val export = workerExport(output = savedOutput())
    try {
        firstWorker.submit(export)
        check(awaitWorkerResult(export).status == ReportRecordingStatus.UNDETERMINED)
        firstWorker.cleanupConfirmed(java.time.Instant.now().plusSeconds(172800))
        check(Files.isRegularFile(finalZipFile(directory, syntheticReportId)))
    } finally {
        firstWorker.close()
    }

    val journal = journalFile(directory, syntheticReportId)
    check(Files.isRegularFile(journal)) { "Accepted export left no durable recovery journal" }
    val job = readJournalObject(directory, syntheticReportId)
    check(job.getValue("stage").jsonPrimitive.content == "UPLOAD_UNCONFIRMED") { job }
    check(job.getValue("matchId").jsonPrimitive.content == syntheticMatchId.toString())
    check(job.getValue("recordingId").jsonPrimitive.content == workerRecordingId.toString())
    check(job.getValue("recordTick").jsonPrimitive.long == 6_000L)
    val sourceObject = job.getValue("source").jsonObject
    val sourcePath = Path.of(sourceObject.getValue("path").jsonPrimitive.content)
    check(sourcePath.startsWith(directory.resolve("sources").toAbsolutePath().normalize()))
    check(Files.isRegularFile(sourcePath) && sha256File(sourcePath) == sourceHash)
    check(sourceObject.getValue("closed").jsonPrimitive.content == "true")
    val window = job.getValue("window").jsonObject
    check(window.getValue("startTick").jsonPrimitive.long == 3_600L)
    check(window.getValue("endTick").jsonPrimitive.long == 6_002L)
    check(window.getValue("markerTick").jsonPrimitive.long == 2_400L)
    check(firstClient.uploads.size == 1)
    val firstUpload = firstClient.uploads.single()
    checkFragmentIntegrity(firstUpload.path, 2_402L, 2_400L, syntheticReportId)

    val restoredClient = ScriptedArchiveClient().apply {
        processingResult = ReportArchiveUploadResult.CONFLICT // 409 on PROCESSING for an already confirmed archive.
        uploadResult = ReportArchiveUploadResult.SAVED
        onProcessing = {
            check(journalStage(directory, syntheticReportId) == "LOCAL_READY")
            check(firstUpload.sha256 == sha256File(finalZipFile(directory, syntheticReportId)))
            ReportArchiveUploadResult.CONFLICT
        }
        onUpload = {
            check(journalStage(directory, syntheticReportId) != "CONFIRMED")
            ReportArchiveUploadResult.SAVED
        }
    }
    val restoredWorker = ReportArchiveWorker(workerSettings(directory), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), restoredClient)
    try {
        awaitWorkerCondition("automatic restored upload without a new submit") { restoredClient.uploads.isNotEmpty() }
        awaitWorkerCondition("restored archive confirmed") { journalStage(directory, syntheticReportId) == "CONFIRMED" }
        check(restoredClient.uploads.size == 1)
        val upload = restoredClient.uploads.single()
        check(upload.reportId == syntheticReportId)
        check(upload.matchId == syntheticMatchId)
        check(upload.recordingId == workerRecordingId)
        check(upload.recordTick == 6_000L)
        check(upload.path == finalZipFile(directory, syntheticReportId))
        check(upload.sha256 == firstUpload.sha256 && upload.sha256 == sha256File(upload.path))
        check(upload.sizeBytes == firstUpload.sizeBytes)
        check(restoredClient.events.toList() == listOf("processing", "upload")) { restoredClient.events }
        check(sha256File(sourcePath) == sourceHash)
        checkFragmentIntegrity(upload.path, 2_402L, 2_400L, syntheticReportId)
        val confirmed = readJournalObject(directory, syntheticReportId)
        check(confirmed.getValue("stage").jsonPrimitive.content == "CONFIRMED")
        check(confirmed.getValue("sha256").jsonPrimitive.content == upload.sha256)
    } finally {
        restoredWorker.close()
    }

    val receipt = Files.readString(journal)
    val thirdClient = ScriptedArchiveClient()
    val thirdWorker = ReportArchiveWorker(workerSettings(directory), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), thirdClient)
    try {
        Thread.sleep(400L)
        check(thirdClient.events.isEmpty() && thirdClient.uploads.isEmpty())
        check(journalStage(directory, syntheticReportId) == "CONFIRMED")
        check(Files.readString(journal) == receipt)
        val expires = java.time.Instant.parse(
            readJournalObject(directory, syntheticReportId).getValue("updatedAt").jsonPrimitive.content
        ).plusSeconds(86400)
        val zip = finalZipFile(directory, syntheticReportId)
        val meta = zip.resolveSibling("${zip.fileName}.json")
        thirdWorker.cleanupConfirmed(expires.minusNanos(1))
        check(Files.exists(zip) && Files.exists(meta))
        val original = Files.readAllBytes(zip)
        Files.write(zip, byteArrayOf(1))
        thirdWorker.cleanupConfirmed(expires)
        check(Files.exists(zip) && Files.exists(meta))
        Files.write(zip, original)
        thirdWorker.cleanupConfirmed(expires)
        check(Files.notExists(zip) && Files.notExists(meta))
        thirdWorker.cleanupConfirmed(expires.plusSeconds(1))
        check(Files.readString(journal) == receipt && sha256File(sourcePath) == sourceHash)
        check(sha256File(workerSource) == sourceHash && thirdClient.events.isEmpty())
    } finally {
        thirdWorker.close()
    }
}

private fun recoveryOrderingAndValidation() = withWorkerDirectory { directory ->
    val client = ScriptedArchiveClient()
    client.onProcessing = {
        val job = readJournalObject(directory, syntheticReportId)
        check(job.getValue("stage").jsonPrimitive.content == "LOCAL_READY") { "PROCESSING preceded durable journal" }
        val finalPath = finalZipFile(directory, syntheticReportId)
        check(Files.isRegularFile(finalPath))
        val hash = sha256File(finalPath)
        check(job.getValue("sha256").jsonPrimitive.content == hash)
        check(job.getValue("finalPath").jsonPrimitive.content == finalPath.toAbsolutePath().normalize().toString())
        check(job.getValue("sidecarPath").jsonPrimitive.content == sidecarFile(directory, syntheticReportId).toAbsolutePath().normalize().toString())
        val source = job.getValue("source").jsonObject
        check(source.getValue("sha256").jsonPrimitive.content == source.getValue("sha256").jsonPrimitive.content.lowercase())
        check(source.getValue("sha256").jsonPrimitive.content.matches(Regex("[0-9a-f]{64}")))
        check(source.getValue("closed").jsonPrimitive.content == "true")
        check(Path.of(source.getValue("path").jsonPrimitive.content).startsWith(directory.resolve("sources").toAbsolutePath().normalize()))
        val sidecar = Json.parseToJsonElement(Files.readString(sidecarFile(directory, syntheticReportId))).jsonObject
        check(sidecar.getValue("status").jsonPrimitive.content == "READY")
        check(sidecar.getValue("matchId").jsonPrimitive.content == syntheticMatchId.toString())
        check(sidecar.getValue("recordingId").jsonPrimitive.content == workerRecordingId.toString())
        check(sidecar.getValue("recordTick").jsonPrimitive.long == 6_000L)
        check(sidecar.getValue("startTick").jsonPrimitive.long == 3_600L)
        check(sidecar.getValue("endTick").jsonPrimitive.long == 6_002L)
        check(sidecar.getValue("markerTick").jsonPrimitive.long == 2_400L)
        check(sidecar.getValue("sourceSha256").jsonPrimitive.content == source.getValue("sha256").jsonPrimitive.content)
        check(sidecar.getValue("sha256").jsonPrimitive.content == hash)
        check(sidecar.getValue("sizeBytes").jsonPrimitive.long == Files.size(finalPath))
        ReportArchiveUploadResult.SAVED
    }
    val worker = ReportArchiveWorker(workerSettings(directory), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), client)
    try {
        val export = workerExport(output = savedOutput())
        check(worker.submit(export) == ReportRecordingStatus.PENDING)
        check(Files.isRegularFile(journalFile(directory, syntheticReportId))) { "Journal must exist before return" }
        check(awaitWorkerResult(export).status == ReportRecordingStatus.READY)
        check(client.uploads.size == 1)
        check(journalStage(directory, syntheticReportId) == "CONFIRMED")
    } finally {
        worker.close()
    }
}

private fun recoveryFragmentReuseAndQuarantine() = withWorkerDirectory { root ->
    // Verified fragment can be reused even after the original snapshot is gone.
    val reuseDir = root.resolve("reuse")
    val firstClient = ScriptedArchiveClient()
    val firstWorker = ReportArchiveWorker(workerSettings(reuseDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), firstClient)
    try {
        val export = workerExport(output = savedOutput())
        firstWorker.submit(export)
        check(awaitWorkerResult(export).status == ReportRecordingStatus.READY)
    } finally {
        firstWorker.close()
    }
    updateJournalObject(reuseDir, syntheticReportId) {
        it["stage"] = JsonPrimitive("UPLOAD_UNCONFIRMED")
    }
    val source = Path.of(readJournalObject(reuseDir, syntheticReportId).getValue("source").jsonObject.getValue("path").jsonPrimitive.content)
    Files.delete(source)
    val reuseClient = ScriptedArchiveClient()
    reuseClient.onProcessing = { ReportArchiveUploadResult.CONFLICT }
    val reuseWorker = ReportArchiveWorker(
        workerSettings(reuseDir),
        LoggerFactory.getLogger("ReportArchiveRecoveryTest"),
        reuseClient,
        ReportFlashbackExporter { _, _, _, _ -> error("Verified fragment must not be exported again") },
    )
    try {
        awaitWorkerCondition("fragment reused without source") { reuseClient.uploads.isNotEmpty() }
        awaitWorkerCondition("reused fragment confirmed") { journalStage(reuseDir, syntheticReportId) == "CONFIRMED" }
        check(reuseClient.uploads.size == 1)
        check(reuseClient.uploads.single().sha256 == sha256File(finalZipFile(reuseDir, syntheticReportId)))
        check(reuseClient.events.toList() == listOf("processing", "upload"))
        checkFragmentIntegrity(finalZipFile(reuseDir, syntheticReportId), 2_402L, 2_400L, syntheticReportId)
    } finally {
        reuseWorker.close()
    }

    // Corrupt fragment with a confirmed source is quarantined and re-exported.
    val corruptDir = root.resolve("corrupt")
    val seedWorker = ReportArchiveWorker(workerSettings(corruptDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), ScriptedArchiveClient())
    try {
        val export = workerExport(output = savedOutput())
        seedWorker.submit(export)
        check(awaitWorkerResult(export).status == ReportRecordingStatus.READY)
    } finally {
        seedWorker.close()
    }
    updateJournalObject(corruptDir, syntheticReportId) {
        it["stage"] = JsonPrimitive("UPLOAD_UNCONFIRMED")
    }
    Files.writeString(finalZipFile(corruptDir, syntheticReportId), "not a zip")
    val corruptClient = ScriptedArchiveClient()
    val corruptWorker = ReportArchiveWorker(workerSettings(corruptDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), corruptClient)
    try {
        awaitWorkerCondition("corrupt fragment re-exported") { corruptClient.uploads.isNotEmpty() }
        awaitWorkerCondition("re-export confirmed") { journalStage(corruptDir, syntheticReportId) == "CONFIRMED" }
        check(corruptClient.uploads.size == 1)
        val upload = corruptClient.uploads.single()
        check(upload.sha256 == sha256File(finalZipFile(corruptDir, syntheticReportId)))
        checkFragmentIntegrity(upload.path, 2_402L, 2_400L, syntheticReportId)
        check(readJournalObject(corruptDir, syntheticReportId).getValue("sha256").jsonPrimitive.content == upload.sha256)
        val quarantine = corruptDir.resolve("recovery").resolve("quarantine")
        check(Files.isDirectory(quarantine))
        check(Files.list(quarantine).use { it.anyMatch { path -> path.fileName.toString().contains(syntheticReportId.toString()) } })
    } finally {
        corruptWorker.close()
    }

    // Missing source and missing fragment fail closed with a safe reason.
    val lostDir = root.resolve("lost")
    val lostSeed = ReportArchiveWorker(workerSettings(lostDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), ScriptedArchiveClient())
    try {
        val export = workerExport(output = savedOutput())
        lostSeed.submit(export)
        check(awaitWorkerResult(export).status == ReportRecordingStatus.READY)
    } finally {
        lostSeed.close()
    }
    updateJournalObject(lostDir, syntheticReportId) {
        it["stage"] = JsonPrimitive("UPLOAD_UNCONFIRMED")
    }
    val lostSource = Path.of(readJournalObject(lostDir, syntheticReportId).getValue("source").jsonObject.getValue("path").jsonPrimitive.content)
    Files.delete(lostSource)
    Files.deleteIfExists(finalZipFile(lostDir, syntheticReportId))
    Files.deleteIfExists(sidecarFile(lostDir, syntheticReportId))
    val lostClient = ScriptedArchiveClient()
    var lostReason: String? = null
    lostClient.onUnavailable = { reason ->
        lostReason = reason
        ReportArchiveUploadResult.SAVED
    }
    val lostWorker = ReportArchiveWorker(workerSettings(lostDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), lostClient)
    try {
        awaitEvent(lostClient, "unavailable")
        awaitWorkerCondition("lost source journal preserved as unavailable") {
            journalStage(lostDir, syntheticReportId) == "UNAVAILABLE"
        }
        check(lostReason == "Recording source is unavailable")
        check(lostClient.uploads.isEmpty())
        check(Files.isRegularFile(journalFile(lostDir, syntheticReportId))) { "Journal evidence must be preserved" }
    } finally {
        lostWorker.close()
    }

    // A changed managed source cannot be silently re-bound.
    val changedDir = root.resolve("changed")
    val changedSeed = ReportArchiveWorker(workerSettings(changedDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), ScriptedArchiveClient())
    try {
        val export = workerExport(output = savedOutput())
        changedSeed.submit(export)
        check(awaitWorkerResult(export).status == ReportRecordingStatus.READY)
    } finally {
        changedSeed.close()
    }
    updateJournalObject(changedDir, syntheticReportId) {
        it["stage"] = JsonPrimitive("UPLOAD_UNCONFIRMED")
    }
    val changedSource = Path.of(readJournalObject(changedDir, syntheticReportId).getValue("source").jsonObject.getValue("path").jsonPrimitive.content)
    Files.writeString(changedSource, "tampered", java.nio.file.StandardOpenOption.APPEND)
    Files.deleteIfExists(finalZipFile(changedDir, syntheticReportId))
    Files.deleteIfExists(sidecarFile(changedDir, syntheticReportId))
    val changedClient = ScriptedArchiveClient()
    var changedReason: String? = null
    changedClient.onUnavailable = { reason ->
        changedReason = reason
        ReportArchiveUploadResult.SAVED
    }
    val changedWorker = ReportArchiveWorker(workerSettings(changedDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), changedClient)
    try {
        awaitEvent(changedClient, "unavailable")
        awaitWorkerCondition("changed source journal preserved as unavailable") {
            journalStage(changedDir, syntheticReportId) == "UNAVAILABLE"
        }
        check(changedReason == "Recording source is unavailable")
        check(changedClient.uploads.isEmpty())
    } finally {
        changedWorker.close()
    }
}

private fun recoveryLegacyAndCorruptJournals() = withWorkerDirectory { root ->
    // Legacy sidecar next to a ZIP, without a recovery journal, must never auto-restore.
    val legacyDir = root.resolve("legacy")
    val legacyZip = finalZipFile(legacyDir, syntheticReportId)
    Files.createDirectories(legacyZip.parent)
    Files.copy(workerSource, legacyZip)
    val legacyHash = sha256File(legacyZip)
    Files.writeString(
        sidecarFile(legacyDir, syntheticReportId),
        """{"recordingId":"${workerRecordingId}","reportId":"${syntheticReportId}","recordTick":6000,"sourceTotalTicks":6002,"startTick":3600,"endTick":6002,"markerTick":2400,"status":"READY","sha256":"$legacyHash","sizeBytes":${Files.size(legacyZip)}}""",
    )
    val legacyClient = ScriptedArchiveClient()
    val legacyWorker = ReportArchiveWorker(workerSettings(legacyDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), legacyClient)
    try {
        Thread.sleep(350L)
        check(legacyClient.events.isEmpty() && legacyClient.uploads.isEmpty())
        check(Files.isRegularFile(legacyZip) && sha256File(legacyZip) == legacyHash)
        check(!Files.exists(legacyDir.resolve("recovery")))
    } finally {
        legacyWorker.close()
    }

    // Corrupt/foreign journals are quarantined; a valid unclosed journal fails closed without upload.
    val corruptDir = root.resolve("journals")
    Files.createDirectories(corruptDir.resolve("recovery"))
    Files.writeString(corruptDir.resolve("recovery").resolve("${syntheticReportId}.json"), "{broken")
    val validUnclosedId = UUID.fromString("12121212-1212-4212-8212-121212121212")
    writeJournal(corruptDir, validUnclosedId, stage = "WAITING_SOURCE")
    val corruptClient = ScriptedArchiveClient()
    var unclosedReason: String? = null
    corruptClient.onUnavailable = { reason ->
        unclosedReason = reason
        ReportArchiveUploadResult.SAVED
    }
    val corruptWorker = ReportArchiveWorker(workerSettings(corruptDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), corruptClient)
    try {
        awaitEvent(corruptClient, "unavailable")
        awaitWorkerCondition("unclosed journal preserved as unavailable") {
            journalStage(corruptDir, validUnclosedId) == "UNAVAILABLE"
        }
        check(unclosedReason == "Recording was not closed before restart")
        check(corruptClient.uploads.isEmpty())
        val quarantine = corruptDir.resolve("recovery").resolve("quarantine")
        awaitWorkerCondition("corrupt journal quarantined") {
            Files.isDirectory(quarantine) && Files.list(quarantine).use { it.anyMatch { path -> path.fileName.toString().startsWith(syntheticReportId.toString()) } }
        }
    } finally {
        corruptWorker.close()
    }

    // Recovery disabled leaves the journal untouched and performs no network work.
    val disabledRecoveryDir = root.resolve("disabled-recovery")
    writeJournal(disabledRecoveryDir, validUnclosedId, stage = "WAITING_SOURCE")
    val disabledClient = ScriptedArchiveClient()
    val disabledWorker = ReportArchiveWorker(
        workerSettings(disabledRecoveryDir, recoveryEnabled = false),
        LoggerFactory.getLogger("ReportArchiveRecoveryTest"),
        disabledClient,
    )
    try {
        Thread.sleep(350L)
        check(disabledClient.events.isEmpty() && disabledClient.uploads.isEmpty())
        check(journalStage(disabledRecoveryDir, validUnclosedId) == "WAITING_SOURCE")
    } finally {
        disabledWorker.close()
    }
}

private fun recoveryRetriesAndConflicts() = withWorkerDirectory { root ->
    // Bounded transient upload retries reuse the exact same bytes and identifiers.
    val retryDir = root.resolve("retries")
    val retryUploads = AtomicInteger()
    val retryClient = ScriptedArchiveClient()
    retryClient.onUpload = { archive ->
        check(archive.sha256 == sha256File(archive.path))
        if (retryUploads.incrementAndGet() < 3) ReportArchiveUploadResult.UNDETERMINED
        else ReportArchiveUploadResult.SAVED
    }
    val retryWorker = ReportArchiveWorker(workerSettings(retryDir, uploadAttempts = 3), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), retryClient)
    try {
        val export = workerExport(output = savedOutput())
        retryWorker.submit(export)
        check(awaitWorkerResult(export).status == ReportRecordingStatus.READY)
        check(retryClient.uploads.size == 3)
        check(retryClient.uploads.all { it.sha256 == retryClient.uploads[0].sha256 && it.path == retryClient.uploads[0].path && it.sizeBytes == retryClient.uploads[0].sizeBytes })
        check(retryClient.events.none { it == "unavailable" || it == "failed" })
        check(journalStage(retryDir, syntheticReportId) == "CONFIRMED")
    } finally {
        retryWorker.close()
    }

    // Exhausting retries preserves the journal; a later restart confirms after PROCESSING 409.
    val exhaustDir = root.resolve("exhausted")
    val exhaustClient = ScriptedArchiveClient().apply { uploadResult = ReportArchiveUploadResult.UNDETERMINED }
    val exhaustWorker = ReportArchiveWorker(workerSettings(exhaustDir, uploadAttempts = 2), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), exhaustClient)
    try {
        val export = workerExport(output = savedOutput())
        exhaustWorker.submit(export)
        check(awaitWorkerResult(export).status == ReportRecordingStatus.UNDETERMINED)
        check(exhaustClient.uploads.size == 2)
        check(exhaustClient.events.none { it == "unavailable" || it == "failed" })
        check(journalStage(exhaustDir, syntheticReportId) == "UPLOAD_UNCONFIRMED")
        check(readJournalObject(exhaustDir, syntheticReportId).getValue("source").jsonObject.getValue("closed").jsonPrimitive.content == "true")
        check(Files.isRegularFile(finalZipFile(exhaustDir, syntheticReportId)))
    } finally {
        exhaustWorker.close()
    }
    val exhaustRestoreClient = ScriptedArchiveClient().apply {
        processingResult = ReportArchiveUploadResult.CONFLICT
        uploadResult = ReportArchiveUploadResult.SAVED
    }
    val exhaustRestoreWorker = ReportArchiveWorker(workerSettings(exhaustDir, uploadAttempts = 2), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), exhaustRestoreClient)
    try {
        awaitWorkerCondition("restored after exhausted retries") { exhaustRestoreClient.uploads.isNotEmpty() }
        awaitWorkerCondition("confirmed after restart") { journalStage(exhaustDir, syntheticReportId) == "CONFIRMED" }
        check(exhaustRestoreClient.uploads.size == 1)
        check(exhaustRestoreClient.events.toList() == listOf("processing", "upload"))
    } finally {
        exhaustRestoreWorker.close()
    }

    // PROCESSING 409 does not imply READY: the identical PUT must still confirm.
    val conflictStatusDir = root.resolve("processing-conflict")
    val conflictStatusClient = ScriptedArchiveClient().apply {
        processingResult = ReportArchiveUploadResult.CONFLICT
        uploadResult = ReportArchiveUploadResult.SAVED
    }
    conflictStatusClient.onUpload = {
        check(journalStage(conflictStatusDir, syntheticReportId) != "CONFIRMED")
        ReportArchiveUploadResult.SAVED
    }
    val conflictStatusWorker = ReportArchiveWorker(workerSettings(conflictStatusDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), conflictStatusClient)
    try {
        val export = workerExport(output = savedOutput())
        conflictStatusWorker.submit(export)
        check(awaitWorkerResult(export).status == ReportRecordingStatus.READY)
        check(conflictStatusClient.uploads.size == 1)
        check(journalStage(conflictStatusDir, syntheticReportId) == "CONFIRMED")
    } finally {
        conflictStatusWorker.close()
    }

    // Upload 409 is preserved as unresolved, never downgraded, and can be reconciled later.
    val uploadConflictDir = root.resolve("upload-conflict")
    val uploadConflictClient = ScriptedArchiveClient().apply { uploadResult = ReportArchiveUploadResult.CONFLICT }
    val uploadConflictWorker = ReportArchiveWorker(workerSettings(uploadConflictDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), uploadConflictClient)
    var conflictSha = ""
    try {
        val export = workerExport(output = savedOutput())
        uploadConflictWorker.submit(export)
        check(awaitWorkerResult(export).status == ReportRecordingStatus.UNDETERMINED)
        check(uploadConflictClient.uploads.size == 1)
        conflictSha = uploadConflictClient.uploads.single().sha256
        check(uploadConflictClient.events.none { it == "unavailable" || it == "failed" })
        check(journalStage(uploadConflictDir, syntheticReportId) == "UPLOAD_UNCONFIRMED")
        check(readJournalObject(uploadConflictDir, syntheticReportId).getValue("sha256").jsonPrimitive.content == conflictSha)
    } finally {
        uploadConflictWorker.close()
    }
    val reconcileClient = ScriptedArchiveClient().apply {
        processingResult = ReportArchiveUploadResult.CONFLICT
        uploadResult = ReportArchiveUploadResult.SAVED
    }
    val reconcileWorker = ReportArchiveWorker(workerSettings(uploadConflictDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), reconcileClient)
    try {
        awaitWorkerCondition("upload conflict reconciled") { reconcileClient.uploads.isNotEmpty() }
        awaitWorkerCondition("conflict journal confirmed") { journalStage(uploadConflictDir, syntheticReportId) == "CONFIRMED" }
        check(reconcileClient.uploads.single().sha256 == conflictSha)
        check(reconcileClient.events.toList() == listOf("processing", "upload"))
    } finally {
        reconcileWorker.close()
    }

    // Permanent rejections are reported with safe reasons and are not retried.
    val rejectedUploadDir = root.resolve("rejected-upload")
    val rejectedUploadClient = ScriptedArchiveClient().apply { uploadResult = ReportArchiveUploadResult.REJECTED }
    val rejectedUploadWorker = ReportArchiveWorker(workerSettings(rejectedUploadDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), rejectedUploadClient)
    try {
        val export = workerExport(output = savedOutput())
        rejectedUploadWorker.submit(export)
        check(awaitWorkerResult(export).status == ReportRecordingStatus.FAILED)
        check(rejectedUploadClient.uploads.size == 1)
        check(rejectedUploadClient.events.contains("failed"))
        check(journalStage(rejectedUploadDir, syntheticReportId) == "FAILED")
    } finally {
        rejectedUploadWorker.close()
    }
    val rejectedStatusDir = root.resolve("rejected-status")
    val rejectedStatusClient = ScriptedArchiveClient().apply { processingResult = ReportArchiveUploadResult.REJECTED }
    val rejectedStatusWorker = ReportArchiveWorker(workerSettings(rejectedStatusDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), rejectedStatusClient)
    try {
        val export = workerExport(output = savedOutput())
        rejectedStatusWorker.submit(export)
        check(awaitWorkerResult(export).status == ReportRecordingStatus.FAILED)
        check(rejectedStatusClient.uploads.isEmpty())
        check(!rejectedStatusClient.events.contains("unavailable"))
        check(journalStage(rejectedStatusDir, syntheticReportId) == "FAILED")
    } finally {
        rejectedStatusWorker.close()
    }
}

private fun recoveryLocksAndDuplicates() = withWorkerDirectory { directory ->
    val uploadStarted = CountDownLatch(1)
    val releaseUpload = CountDownLatch(1)
    val clientA = ScriptedArchiveClient()
    clientA.onUpload = {
        uploadStarted.countDown()
        releaseUpload.await(10L, TimeUnit.SECONDS)
        ReportArchiveUploadResult.SAVED
    }
    val workerA = ReportArchiveWorker(workerSettings(directory), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), clientA)
    val export = workerExport(output = savedOutput())
    try {
        workerA.submit(export)
        check(uploadStarted.await(10L, TimeUnit.SECONDS))
        check(journalStage(directory, syntheticReportId) == "LOCAL_READY")
        val clientB = ScriptedArchiveClient()
        val workerB = ReportArchiveWorker(workerSettings(directory), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), clientB)
        try {
            Thread.sleep(600L)
            check(clientB.events.isEmpty() && clientB.uploads.isEmpty()) { "Concurrent worker processed the same report" }
            check(journalStage(directory, syntheticReportId) == "LOCAL_READY")
            releaseUpload.countDown()
            check(awaitWorkerResult(export).status == ReportRecordingStatus.READY)
            awaitWorkerCondition("journal confirmed by first worker") { journalStage(directory, syntheticReportId) == "CONFIRMED" }
            Thread.sleep(700L)
            check(clientB.events.isEmpty() && clientB.uploads.isEmpty()) { "Second worker duplicated confirmed report" }
            check(journalStage(directory, syntheticReportId) == "CONFIRMED")
        } finally {
            workerB.close()
        }
    } finally {
        releaseUpload.countDown()
        workerA.close()
    }

    // A conflicting export for an existing report journal must not overwrite it or notify the backend.
    val conflictClient = ScriptedArchiveClient()
    val conflictWorker = ReportArchiveWorker(workerSettings(directory), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), conflictClient)
    try {
        val conflicting = workerExport(reportId = syntheticReportId, tick = 6_001L, output = savedOutput())
        conflictWorker.submit(conflicting)
        check(awaitWorkerResult(conflicting).status == ReportRecordingStatus.FAILED)
        check(conflictClient.events.isEmpty() && conflictClient.uploads.isEmpty())
        val job = readJournalObject(directory, syntheticReportId)
        check(job.getValue("stage").jsonPrimitive.content == "CONFIRMED")
        check(job.getValue("recordTick").jsonPrimitive.long == 6_000L)
    } finally {
        conflictWorker.close()
    }
}

private fun recoveryStopPhases() = withWorkerDirectory { root ->
    // Stop after the initial journal is durable, before the recording is closed.
    val waitDir = root.resolve("wait")
    val pending = CompletableFuture<Any>()
    val waitClient = ScriptedArchiveClient()
    val waitWorker = ReportArchiveWorker(workerSettings(waitDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), waitClient)
    val waitExport = workerExport(output = pending)
    try {
        waitWorker.submit(waitExport)
        check(journalStage(waitDir, syntheticReportId) == "WAITING_SOURCE")
        waitWorker.close()
        check(waitExport.result.isDone && waitExport.result.join().status == ReportRecordingStatus.UNDETERMINED)
        check(journalStage(waitDir, syntheticReportId) == "WAITING_SOURCE")
    } finally {
        waitWorker.close()
    }
    val waitRestoreClient = ScriptedArchiveClient()
    val waitRestoreWorker = ReportArchiveWorker(workerSettings(waitDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), waitRestoreClient)
    try {
        awaitEvent(waitRestoreClient, "unavailable")
        awaitWorkerCondition("unclosed journal unavailable") { journalStage(waitDir, syntheticReportId) == "UNAVAILABLE" }
        check(waitRestoreClient.uploads.isEmpty())
    } finally {
        waitRestoreWorker.close()
    }

    // Stop during export leaves a partial file; recovery quarantines it and re-exports from source.
    val exportDir = root.resolve("during-export")
    val exportStarted = CountDownLatch(1)
    val blockingExporter = ReportFlashbackExporter { _, _, _, output ->
        Files.writeString(output, "partial-export")
        exportStarted.countDown()
        CountDownLatch(1).await()
        throw java.io.IOException("unreachable")
    }
    val exportClient = ScriptedArchiveClient()
    val exportWorker = ReportArchiveWorker(workerSettings(exportDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), exportClient, blockingExporter)
    val export = workerExport(output = savedOutput())
    try {
        exportWorker.submit(export)
        check(exportStarted.await(10L, TimeUnit.SECONDS))
        exportWorker.close()
        check(export.result.isDone && export.result.join().status == ReportRecordingStatus.UNDETERMINED)
        val job = readJournalObject(exportDir, syntheticReportId)
        check(job.getValue("stage").jsonPrimitive.content == "PROCESSING")
        check(job.getValue("source").jsonObject.getValue("closed").jsonPrimitive.content == "true")
        check(Files.isRegularFile(finalZipFile(exportDir, syntheticReportId)))
        check(exportClient.uploads.isEmpty())
    } finally {
        exportWorker.close()
    }
    val exportRestoreClient = ScriptedArchiveClient()
    val exportRestoreWorker = ReportArchiveWorker(workerSettings(exportDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), exportRestoreClient)
    try {
        awaitWorkerCondition("re-export after interrupted export") { exportRestoreClient.uploads.isNotEmpty() }
        awaitWorkerCondition("re-export confirmed") { journalStage(exportDir, syntheticReportId) == "CONFIRMED" }
        check(exportRestoreClient.uploads.size == 1)
        checkFragmentIntegrity(finalZipFile(exportDir, syntheticReportId), 2_402L, 2_400L, syntheticReportId)
        val quarantine = exportDir.resolve("recovery").resolve("quarantine")
        check(Files.isDirectory(quarantine) && Files.list(quarantine).use { it.anyMatch { path -> path.fileName.toString().contains(syntheticReportId.toString()) } })
    } finally {
        exportRestoreWorker.close()
    }

    // Stop after the verified ZIP exists but during PROCESSING: verified bytes are reused without re-export.
    val uploadDir = root.resolve("after-zip")
    val processingStarted = CountDownLatch(1)
    val uploadClient = ScriptedArchiveClient()
    uploadClient.onProcessing = {
        processingStarted.countDown()
        CountDownLatch(1).await(30L, TimeUnit.SECONDS)
        ReportArchiveUploadResult.SAVED
    }
    val uploadWorker = ReportArchiveWorker(workerSettings(uploadDir), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), uploadClient)
    val uploadExport = workerExport(output = savedOutput())
    var expectedHash = ""
    try {
        uploadWorker.submit(uploadExport)
        check(processingStarted.await(10L, TimeUnit.SECONDS))
        val stage = journalStage(uploadDir, syntheticReportId)
        check(stage == "LOCAL_READY") { "Unexpected stage before PROCESSING: $stage" }
        check(Files.isRegularFile(finalZipFile(uploadDir, syntheticReportId)))
        expectedHash = sha256File(finalZipFile(uploadDir, syntheticReportId))
        check(readJournalObject(uploadDir, syntheticReportId).getValue("sha256").jsonPrimitive.content == expectedHash)
        uploadWorker.close()
        check(uploadExport.result.isDone && uploadExport.result.join().status == ReportRecordingStatus.UNDETERMINED)
        check(journalStage(uploadDir, syntheticReportId) in setOf("LOCAL_READY", "UPLOAD_UNCONFIRMED"))
        check(Files.isRegularFile(finalZipFile(uploadDir, syntheticReportId)))
        check(sha256File(finalZipFile(uploadDir, syntheticReportId)) == expectedHash)
        check(uploadClient.uploads.isEmpty())
    } finally {
        uploadWorker.close()
    }
    val uploadRestoreClient = ScriptedArchiveClient()
    val uploadRestoreWorker = ReportArchiveWorker(
        workerSettings(uploadDir),
        LoggerFactory.getLogger("ReportArchiveRecoveryTest"),
        uploadRestoreClient,
        ReportFlashbackExporter { _, _, _, _ -> error("Verified fragment must not be exported again") },
    )
    try {
        awaitWorkerCondition("fragment uploaded after stop") { uploadRestoreClient.uploads.isNotEmpty() }
        awaitWorkerCondition("fragment confirmed after stop") { journalStage(uploadDir, syntheticReportId) == "CONFIRMED" }
        check(uploadRestoreClient.uploads.size == 1)
        check(uploadRestoreClient.uploads.single().sha256 == expectedHash)
        check(uploadRestoreClient.events.toList() == listOf("processing", "upload"))
    } finally {
        uploadRestoreWorker.close()
    }
}

private fun recoveryMultipleReportsSameTick() = withWorkerDirectory { directory ->
    val sourceHash = sha256File(workerSource)
    val firstClient = ScriptedArchiveClient().apply { uploadResult = ReportArchiveUploadResult.UNDETERMINED }
    val firstWorker = ReportArchiveWorker(workerSettings(directory, queue = 2), LoggerFactory.getLogger("ReportArchiveRecoveryTest"), firstClient)
    try {
        val first = workerExport(tick = 6_000L, output = savedOutput())
        val second = workerExport(reportId = workerOtherReportId, tick = 6_000L, output = savedOutput())
        firstWorker.submit(first)
        firstWorker.submit(second)
        check(awaitWorkerResult(first).status == ReportRecordingStatus.UNDETERMINED)
        check(awaitWorkerResult(second).status == ReportRecordingStatus.UNDETERMINED)
    } finally {
        firstWorker.close()
    }
    val firstJob = readJournalObject(directory, syntheticReportId)
    val secondJob = readJournalObject(directory, workerOtherReportId)
    check(firstJob.getValue("source").jsonObject.getValue("path") == secondJob.getValue("source").jsonObject.getValue("path"))
    check(firstJob.getValue("window") == secondJob.getValue("window"))
    check(finalZipFile(directory, syntheticReportId) != finalZipFile(directory, workerOtherReportId))

    val restoredClient = ScriptedArchiveClient()
    val restoredWorker = ReportArchiveWorker(
        workerSettings(directory, queue = 2),
        LoggerFactory.getLogger("ReportArchiveRecoveryTest"),
        restoredClient,
        ReportFlashbackExporter { _, _, _, _ -> error("Verified fragments must not be exported again") },
    )
    try {
        awaitWorkerCondition("both same-tick reports restored") { restoredClient.uploads.size == 2 }
        awaitWorkerCondition("both same-tick reports confirmed") {
            journalStage(directory, syntheticReportId) == "CONFIRMED" &&
                journalStage(directory, workerOtherReportId) == "CONFIRMED"
        }
        check(restoredClient.uploads.map { it.reportId }.toSet() == setOf(syntheticReportId, workerOtherReportId))
        check(restoredClient.uploads.all { it.path == finalZipFile(directory, it.reportId) })
        check(restoredClient.uploads.all { it.sha256 == sha256File(it.path) })
        checkFragmentIntegrity(finalZipFile(directory, syntheticReportId), 2_402L, 2_400L, syntheticReportId)
        checkFragmentIntegrity(finalZipFile(directory, workerOtherReportId), 2_402L, 2_400L, workerOtherReportId)
        check(restoredClient.events.count { it == "processing" } == 2)
        check(restoredClient.events.count { it == "upload" } == 2)
        check(restoredClient.events.none { it == "unavailable" || it == "failed" })
        val sourcePaths = setOf(
            Path.of(firstJob.getValue("source").jsonObject.getValue("path").jsonPrimitive.content),
        )
        check(sourcePaths.all { sha256File(it) == sourceHash && it.startsWith(directory.resolve("sources").toAbsolutePath().normalize()) })
    } finally {
        restoredWorker.close()
    }
}
