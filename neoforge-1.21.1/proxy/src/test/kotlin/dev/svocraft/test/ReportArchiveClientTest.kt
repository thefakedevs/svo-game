package dev.svocraft.test

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.lavafrai.svogame.gameMod.common.replay.OkHttpReportArchiveClient
import ru.lavafrai.svogame.gameMod.common.replay.ReportArchiveUpload
import ru.lavafrai.svogame.gameMod.common.replay.sha256File
import ru.lavafrai.svogame.shared.models.configs.ReportArchiveSettings
import ru.lavafrai.svogame.shared.models.report.ReportArchiveStatus
import ru.lavafrai.svogame.shared.models.report.ReportArchiveUploadResult
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID

private val clientRecordingId: UUID = UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff")
private val clientArchiveSource: Path = Path.of(
    "F:/projects/svocraft/mods&plugins&launcher&server/Neoplay/stage-4a-artifacts/recording-proof/same-tick-report-a.zip",
)

private fun archiveClientSettings(url: String, enabled: Boolean = true, attempts: Int = 2) = ReportArchiveSettings(
    enabled = enabled,
    backendBaseUrl = url,
    backendToken = "synthetic-game-token",
    workDir = "build/unused-archive-client",
    queueCapacity = 1,
    exportTimeoutSeconds = 2L,
    uploadTimeoutSeconds = 2L,
    uploadAttempts = attempts,
    captureRetentionSeconds = 600L,
    maxCaptures = 4,
)

private fun archiveUpload(path: Path = clientArchiveSource) = ReportArchiveUpload(
    reportId = syntheticReportId,
    matchId = syntheticMatchId,
    recordingId = clientRecordingId,
    recordTick = 10_020L,
    path = path,
    sha256 = sha256File(path),
    sizeBytes = Files.size(path),
)

private fun sha256Bytes(bytes: ByteArray): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

private fun archiveContentResponse(ready: Boolean = true): String =
    "{\"status\":\"${if (ready) "READY" else "PROCESSING"}\",\"ready\":$ready,\"error\":null,\"updatedAt\":\"2027-01-01T12:05:00.123456Z\"}"

private fun archiveStatusResponse(status: ReportArchiveStatus, error: String?): String {
    val json = Json { explicitNulls = true }
    return json.encodeToString(JsonObject.serializer(), JsonObject(mapOf(
        "status" to JsonPrimitive(status.name),
        "ready" to JsonPrimitive(false),
        "error" to (error?.let(::JsonPrimitive) ?: JsonNull),
        "updatedAt" to JsonPrimitive("2027-01-01T12:05:00.123456Z"),
    )))
}

internal fun testReportArchiveClient() {
    uploadContractAndRetry()
    uploadRefusalsAndLimits()
    statusContract()
    println("PASS game archive upload headers, binary hash, retries, limits and status contract")
}

private fun uploadContractAndRetry() {
    LocalReportServer { _, attempt ->
        if (attempt == 1) StubReportReply(500) else StubReportReply(200, archiveContentResponse())
    }.use { server ->
        val client = OkHttpReportArchiveClient(archiveClientSettings(server.url))
        val result = runBlocking { client.upload(archiveUpload()) }
        check(result == ReportArchiveUploadResult.SAVED) { result }
        check(server.requests.size == 2)
        val first = server.requests[0]
        val second = server.requests[1]
        check(first.bodyBytes.contentEquals(second.bodyBytes))
        check(first.bodyBytes.contentEquals(Files.readAllBytes(clientArchiveSource)))
        check(first.method == "PUT" && first.path == "/api/reports/$syntheticReportId/archive/content")
        check(first.authorization == "Bearer synthetic-game-token")
        check(first.headers["content-type"] == "application/zip")
        check(first.headers["content-length"] == Files.size(clientArchiveSource).toString())
        check(first.headers["x-match-id"] == syntheticMatchId.toString())
        check(first.headers["x-recording-id"] == clientRecordingId.toString())
        check(first.headers["x-record-tick"] == "10020")
        check(first.headers["x-archive-sha256"] == sha256File(clientArchiveSource))
        check(sha256File(clientArchiveSource) == sha256Bytes(first.bodyBytes))
        check(server.errors.isEmpty()) { server.errors }
    }
}

private fun uploadRefusalsAndLimits() {
    LocalReportServer { _, _ -> StubReportReply(409) }.use { server ->
        val result = runBlocking { OkHttpReportArchiveClient(archiveClientSettings(server.url)).upload(archiveUpload()) }
        check(result == ReportArchiveUploadResult.CONFLICT && server.requests.size == 1)
    }
    LocalReportServer { _, _ -> StubReportReply(401) }.use { server ->
        val result = runBlocking { OkHttpReportArchiveClient(archiveClientSettings(server.url)).upload(archiveUpload()) }
        check(result == ReportArchiveUploadResult.REJECTED && server.requests.size == 1)
    }
    LocalReportServer { _, _ -> StubReportReply(500) }.use { server ->
        val result = runBlocking { OkHttpReportArchiveClient(archiveClientSettings(server.url)).upload(archiveUpload()) }
        check(result == ReportArchiveUploadResult.UNDETERMINED && server.requests.size == 2)
    }
    LocalReportServer { _, _ -> StubReportReply(200, archiveContentResponse(ready = false)) }.use { server ->
        val result = runBlocking { OkHttpReportArchiveClient(archiveClientSettings(server.url)).upload(archiveUpload()) }
        check(result == ReportArchiveUploadResult.UNDETERMINED && server.requests.size == 1)
    }

    withWorkerDirectory { directory ->
        val empty = Files.createFile(directory.resolve("empty.zip"))
        LocalReportServer { _, _ -> StubReportReply(200, archiveContentResponse()) }.use { server ->
            val result = runBlocking { OkHttpReportArchiveClient(archiveClientSettings(server.url)).upload(archiveUpload(empty)) }
            check(result == ReportArchiveUploadResult.REJECTED && server.requests.isEmpty())
        }
        val huge = directory.resolve("huge.zip")
        RandomAccessFile(huge.toFile(), "rw").use { it.setLength(256L * 1024L * 1024L + 1L) }
        val hugeUpload = archiveUpload(huge).copy(sha256 = "0".repeat(64))
        LocalReportServer { _, _ -> StubReportReply(200, archiveContentResponse()) }.use { server ->
            val result = runBlocking { OkHttpReportArchiveClient(archiveClientSettings(server.url)).upload(hugeUpload) }
            check(result == ReportArchiveUploadResult.REJECTED && server.requests.isEmpty())
        }
    }

    val disabled = OkHttpReportArchiveClient(archiveClientSettings("http://127.0.0.1", enabled = false))
    check(runBlocking { disabled.upload(archiveUpload()) } == ReportArchiveUploadResult.REJECTED)
    check(runBlocking { disabled.processing(syntheticReportId) } == ReportArchiveUploadResult.REJECTED)
}

private fun statusContract() {
    LocalReportServer { request, _ ->
        val root = Json.parseToJsonElement(request.body).jsonObject
        val status = ReportArchiveStatus.valueOf(root.getValue("status").jsonPrimitive.content)
        val error = root.getValue("error").takeUnless { it == JsonNull }?.jsonPrimitive?.content
        StubReportReply(200, archiveStatusResponse(status, error))
    }.use { server ->
        val client = OkHttpReportArchiveClient(archiveClientSettings(server.url))
        check(runBlocking { client.processing(syntheticReportId) } == ReportArchiveUploadResult.SAVED)
        check(runBlocking { client.unavailable(syntheticReportId, "synthetic unavailable") } == ReportArchiveUploadResult.SAVED)
        check(runBlocking { client.failed(syntheticReportId, "synthetic failure") } == ReportArchiveUploadResult.SAVED)
        check(server.requests.size == 3)
        val statuses = server.requests.map {
            Json.parseToJsonElement(it.body).jsonObject.getValue("status").jsonPrimitive.content
        }
        check(statuses == listOf("PROCESSING", "UNAVAILABLE", "FAILED")) { statuses }
        check(server.requests.all {
            Json.parseToJsonElement(it.body).jsonObject.getValue("storageKey") == JsonNull
        })
        check(server.requests.none { it.body.contains("READY") })
    }
}
