package dev.svocraft.test

import org.slf4j.LoggerFactory
import ru.lavafrai.svogame.gameMod.common.replay.ReportArchiveClient
import ru.lavafrai.svogame.gameMod.common.replay.ReportArchiveUpload
import ru.lavafrai.svogame.gameMod.common.replay.ReportArchiveWorker
import ru.lavafrai.svogame.shared.models.configs.ReportArchiveSettings
import ru.lavafrai.svogame.shared.models.report.ReportArchiveUploadResult
import ru.lavafrai.svogame.shared.models.report.ReportRecordingCapture
import ru.lavafrai.svogame.shared.models.report.ReportRecordingExport
import ru.lavafrai.svogame.shared.models.report.ReportRecordingRequest
import ru.lavafrai.svogame.shared.models.report.ReportRecordingStatus
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

enum class FakeOutputStatus { SAVED }

class FakeOutput(private val recordingId: UUID, private val path: Path) {
    fun getRecordingId(): UUID = recordingId
    fun getStatus(): FakeOutputStatus = FakeOutputStatus.SAVED
    fun getPath(): Path = path
    fun getSizeBytes(): Long = Files.size(path)
    fun getMessage(): String? = null
}

private object NoopArchiveClient : ReportArchiveClient {
    override suspend fun processing(reportId: UUID) = ReportArchiveUploadResult.SAVED
    override suspend fun unavailable(reportId: UUID, reason: String) = ReportArchiveUploadResult.SAVED
    override suspend fun failed(reportId: UUID, reason: String) = ReportArchiveUploadResult.SAVED
    override suspend fun upload(archive: ReportArchiveUpload) = ReportArchiveUploadResult.SAVED
}

/** Run with the Neoplay JAR deliberately absent from the classpath. */
fun main() {
    val directory = Files.createTempDirectory(
        Path.of("C:/Users/baechka/AppData/Local/Temp/opencode"),
        "report-no-neoplay-",
    )
    val source = Path.of(
        "F:/projects/svocraft/mods&plugins&launcher&server/Neoplay/stage-4a-artifacts/recording-proof/Neoplay-Stage4a-Long.zip",
    )
    val worker = ReportArchiveWorker(
        ReportArchiveSettings(
            enabled = true,
            backendBaseUrl = "http://127.0.0.1",
            backendToken = "synthetic-game-token",
            workDir = directory.toString(),
            queueCapacity = 1,
            exportTimeoutSeconds = 2L,
            uploadTimeoutSeconds = 2L,
            uploadAttempts = 1,
            recordingsDir = source.parent.toString(),
        ),
        LoggerFactory.getLogger("ReportArchiveLinkageTest"),
        NoopArchiveClient,
    )
    try {
        val reportId = syntheticReportId
        val recordingId = UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff")
        val export = ReportRecordingExport(
            request = ReportRecordingRequest(
                requestId = reportId.toString(),
                reportId = reportId.toString(),
                matchId = syntheticMatchId.toString(),
                recordingId = recordingId.toString(),
                tick = 100L,
            ),
            capture = ReportRecordingCapture(reportId.toString(), recordingId, 100L),
            output = CompletableFuture.completedFuture(FakeOutput(recordingId, source)),
            result = CompletableFuture(),
            markerStatus = ReportRecordingStatus.MARKED,
        )
        worker.submit(export)
        val result = export.result.get(10L, TimeUnit.SECONDS)
        check(result.status == ReportRecordingStatus.UNAVAILABLE) { result }
        check(Files.walk(directory).use { it.noneMatch { path -> Files.isRegularFile(path) && path.toString().endsWith(".zip") } })
        println("PASS archive export fails closed without Neoplay API")
    } finally {
        worker.close()
        Files.walk(directory).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }
}
