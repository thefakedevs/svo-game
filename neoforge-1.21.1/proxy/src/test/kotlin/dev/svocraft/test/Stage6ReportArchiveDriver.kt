package dev.svocraft.test

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.lavafrai.svogame.gameMod.common.replay.OkHttpReportArchiveClient
import ru.lavafrai.svogame.gameMod.common.replay.ReportArchiveUpload
import ru.lavafrai.svogame.gameMod.common.replay.sha256File
import ru.lavafrai.svogame.shared.models.configs.ReportArchiveSettings
import ru.lavafrai.svogame.shared.models.report.ReportArchiveUploadResult
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID

/** Opt-in Stage 6 transport driver. It never prints credentials or authorization headers. */
private const val STAGE6_FIXTURE_DEFAULT =
    "F:/projects/svocraft/mods&plugins&launcher&server/svo-game/neoforge-1.21.1/build/stage-4b-final/both-proof/f350662d-1771-464e-81ef-83c9ad7e0d80.zip"
private const val STAGE6_FIXTURE_SHA256 = "68939ae1b27f481068a0797367a2b173743f0dba57f8ad32332b2e3fef33dc38"
private const val STAGE6_FIXTURE_SIZE = 155_686L
private const val STAGE6_ORIGINAL_REPORT_ID = "f350662d-1771-464e-81ef-83c9ad7e0d80"
private const val STAGE6_MOCK_TOKEN = "svca_mock_only_not_a_real_credential"

private val STAGE6_REPORT_ID: UUID
    get() = UUID.fromString(System.getenv("SVO_STAGE6_REPORT_ID") ?: STAGE6_ORIGINAL_REPORT_ID)
private val STAGE6_MATCH_ID: UUID
    get() = UUID.fromString(System.getenv("SVO_STAGE6_MATCH_ID") ?: "89091488-8eb7-426c-b844-5073d12aefed")
private val STAGE6_RECORDING_ID: UUID
    get() = UUID.fromString(System.getenv("SVO_STAGE6_RECORDING_ID") ?: "fae51006-bf1e-4f06-9b17-51fd6e460d0a")
private val STAGE6_RECORD_TICK: Long
    get() = System.getenv("SVO_STAGE6_RECORD_TICK")?.toLong() ?: 1L

private fun stage6Fixture(): Path {
    val path = Path.of(System.getenv("SVO_STAGE6_FIXTURE") ?: STAGE6_FIXTURE_DEFAULT)
    check(Files.isRegularFile(path)) {
        "Stage 6 B6 fixture is missing: $path. Set SVO_STAGE6_FIXTURE to the stage-4b-final ZIP."
    }
    check(Files.size(path) == STAGE6_FIXTURE_SIZE) { "Unexpected Stage 6 fixture size: ${Files.size(path)}" }
    check(sha256File(path) == STAGE6_FIXTURE_SHA256) { "Unexpected Stage 6 fixture SHA-256" }
    return path
}

private fun stage6Settings(url: String, token: String) = ReportArchiveSettings(
    enabled = true,
    backendBaseUrl = url,
    backendToken = token,
    workDir = "build/stage6-archive-driver-unused",
    queueCapacity = 1,
    exportTimeoutSeconds = 2L,
    uploadTimeoutSeconds = 5L,
    uploadAttempts = 1,
    captureRetentionSeconds = 600L,
    maxCaptures = 4,
)

private fun stage6Upload(path: Path) = ReportArchiveUpload(
    reportId = STAGE6_REPORT_ID,
    matchId = STAGE6_MATCH_ID,
    recordingId = STAGE6_RECORDING_ID,
    recordTick = STAGE6_RECORD_TICK,
    path = path,
    sha256 = STAGE6_FIXTURE_SHA256,
    sizeBytes = STAGE6_FIXTURE_SIZE,
)

private fun stage6Execute(url: String, token: String, fixture: Path): List<ReportArchiveUploadResult> {
    val client = OkHttpReportArchiveClient(stage6Settings(url, token))
    return runBlocking {
        val processing = client.processing(STAGE6_REPORT_ID)
        check(processing == ReportArchiveUploadResult.SAVED) { "PROCESSING was not accepted: $processing" }
        val first = client.upload(stage6Upload(fixture))
        check(first == ReportArchiveUploadResult.SAVED) { "First ZIP upload was not accepted: $first" }
        val repeated = client.upload(stage6Upload(fixture))
        check(repeated == ReportArchiveUploadResult.SAVED) { "Identical ZIP repeat was not accepted: $repeated" }
        listOf(processing, first, repeated)
    }
}

private fun stage6Mock(fixture: Path) {
    val token = System.getenv("SVO_STAGE6_BACKEND_TOKEN") ?: STAGE6_MOCK_TOKEN
    check(token.startsWith("svca_")) { "Stage 6 game credential must be an svca_ credential" }
    LocalReportServer { request, _ ->
        when {
            request.path == "/api/reports/$STAGE6_REPORT_ID/archive" -> StubReportReply(
                200,
                "{\"status\":\"PROCESSING\",\"ready\":false,\"error\":null,\"updatedAt\":\"2027-01-01T12:05:00.123456Z\"}",
            )
            request.path == "/api/reports/$STAGE6_REPORT_ID/archive/content" -> StubReportReply(
                200,
                "{\"status\":\"READY\",\"ready\":true,\"error\":null,\"updatedAt\":\"2027-01-01T12:05:00.123456Z\"}",
            )
            else -> StubReportReply(404)
        }
    }.use { server ->
        val results = stage6Execute(server.url, token, fixture)
        check(results.size == 3)
        check(server.errors.isEmpty()) { server.errors }
        check(server.requests.size == 3) { "Expected PROCESSING + two ZIP PUTs, got ${server.requests.size}" }
        val status = server.requests[0]
        check(status.method == "PUT" && status.path == "/api/reports/$STAGE6_REPORT_ID/archive")
        val statusJson = Json.parseToJsonElement(status.body).jsonObject
        check(statusJson.getValue("status").jsonPrimitive.content == "PROCESSING")
        check(statusJson.getValue("storageKey") == JsonNull)
        check(!status.body.contains("READY"))
        val expectedAuthorization = "Bearer $token"
        check(server.requests.all { it.authorization == expectedAuthorization }) { "Unexpected archive authorization scope" }
        val expectedBytes = Files.readAllBytes(fixture)
        server.requests.drop(1).forEach { request ->
            check(request.method == "PUT" && request.path == "/api/reports/$STAGE6_REPORT_ID/archive/content")
            check(request.bodyBytes.contentEquals(expectedBytes)) { "ZIP bytes differ from stage-4b-final fixture" }
            check(request.headers["content-type"] == "application/zip")
            check(request.headers["content-length"] == STAGE6_FIXTURE_SIZE.toString())
            check(request.headers["x-match-id"] == STAGE6_MATCH_ID.toString())
            check(request.headers["x-recording-id"] == STAGE6_RECORDING_ID.toString())
            check(request.headers["x-record-tick"] == STAGE6_RECORD_TICK.toString())
            check(request.headers["x-archive-sha256"] == STAGE6_FIXTURE_SHA256)
        }
        println("STAGE6_ARCHIVE_DRIVER PASS mode=mock requests=3 fixtureBytes=$STAGE6_FIXTURE_SIZE fixtureSha256=$STAGE6_FIXTURE_SHA256")
    }
}

private val stage6Http: HttpClient = HttpClient.newBuilder()
    .followRedirects(HttpClient.Redirect.NEVER)
    .build()

private fun stage6Request(
    baseUrl: String,
    path: String,
    token: String,
    method: String = "GET",
    body: ByteArray? = null,
    contentType: String? = null,
): HttpResponse<ByteArray> {
    val builder = HttpRequest.newBuilder(URI.create(baseUrl.trimEnd('/') + path))
        .header("Authorization", "Bearer $token")
    if (contentType != null) builder.header("Content-Type", contentType)
    val publisher = if (body == null) {
        HttpRequest.BodyPublishers.noBody()
    } else {
        HttpRequest.BodyPublishers.ofByteArray(body)
    }
    builder.method(method, publisher)
    return stage6Http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray())
}

private fun stage6Sha256(bytes: ByteArray): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

private fun stage6AdminReport(baseUrl: String, adminToken: String): JsonObject {
    val response = stage6Request(baseUrl, "/api/admin/reports/$STAGE6_REPORT_ID", adminToken)
    check(response.statusCode() == 200) { "Admin report GET failed with HTTP ${response.statusCode()}" }
    val root = Json.parseToJsonElement(response.body().toString(Charsets.UTF_8)).jsonObject
    check(root.getValue("id").jsonPrimitive.content == STAGE6_REPORT_ID.toString())
    val archive = root.getValue("archive").jsonObject
    check(archive.getValue("status").jsonPrimitive.content == "READY") { "Archive is not READY" }
    check(archive.getValue("ready").jsonPrimitive.content == "true") { "Archive ready flag is false" }
    return root
}

private fun stage6VerifyDownload(baseUrl: String, adminToken: String, fixture: Path): String {
    stage6AdminReport(baseUrl, adminToken)
    val response = stage6Request(baseUrl, "/api/admin/reports/$STAGE6_REPORT_ID/archive", adminToken)
    check(response.statusCode() == 200) { "Admin archive GET failed with HTTP ${response.statusCode()}" }
    val expected = Files.readAllBytes(fixture)
    val actual = response.body()
    check(actual.contentEquals(expected)) { "Downloaded bytes differ from B6 fixture" }
    check(stage6Sha256(actual) == STAGE6_FIXTURE_SHA256) { "Downloaded SHA-256 mismatch" }
    check(response.headers().firstValue("Content-Length").orElse("") == STAGE6_FIXTURE_SIZE.toString())
    check(response.headers().firstValue("Content-Type").orElse("").startsWith("application/zip"))
    val output = System.getenv("SVO_STAGE6_DOWNLOAD_OUT")?.takeIf { it.isNotBlank() }
    if (output != null) {
        val path = Path.of(output)
        Files.createDirectories(path.parent)
        Files.write(path, actual)
        check(sha256File(path) == STAGE6_FIXTURE_SHA256)
    }
    return stage6Sha256(actual)
}

private fun stage6ForeignRefusal(baseUrl: String, foreignToken: String, adminToken: String) {
    val body = "{\"status\":\"PROCESSING\",\"error\":null,\"storageKey\":null}".toByteArray()
    val response = stage6Request(
        baseUrl,
        "/api/reports/$STAGE6_REPORT_ID/archive",
        foreignToken,
        method = "PUT",
        body = body,
        contentType = "application/json",
    )
    check(response.statusCode() == 403) { "Foreign owner was not refused with HTTP 403: ${response.statusCode()}" }
    // The new report must remain READY after the rejected foreign mutation.
    stage6AdminReport(baseUrl, adminToken)
    println("STAGE6_FOREIGN_OWNER PASS status=403 reportId=$STAGE6_REPORT_ID")
}

private fun stage6Live(fixture: Path) {
    val url = System.getenv("SVO_STAGE6_BACKEND_URL")?.takeIf { it.isNotBlank() }
        ?: error("SVO_STAGE6_BACKEND_URL is required for live mode")
    val token = System.getenv("SVO_STAGE6_BACKEND_TOKEN")?.takeIf { it.isNotBlank() }
        ?: error("SVO_STAGE6_BACKEND_TOKEN is required for live mode")
    val adminToken = System.getenv("SVO_STAGE6_ADMIN_TOKEN")?.takeIf { it.isNotBlank() }
        ?: error("SVO_STAGE6_ADMIN_TOKEN is required for live download verification")
    val foreignToken = System.getenv("SVO_STAGE6_FOREIGN_TOKEN")?.takeIf { it.isNotBlank() }
        ?: error("SVO_STAGE6_FOREIGN_TOKEN is required for foreign-owner refusal")
    val reportId = System.getenv("SVO_STAGE6_REPORT_ID")?.takeIf { it.isNotBlank() }
        ?: error("SVO_STAGE6_REPORT_ID must be a new outer reportId created through owner POST")
    check(reportId != STAGE6_ORIGINAL_REPORT_ID) { "Use a new outer reportId; the original B6 reportId is already occupied" }
    check(STAGE6_REPORT_ID.toString() == reportId)
    check(token.startsWith("svca_")) { "Live game upload requires the scoped svca_ credential, not the Velocity token" }
    check(foreignToken.startsWith("svca_") && foreignToken != token) { "Foreign refusal requires a different scoped credential" }
    stage6Execute(url, token, fixture)
    val downloadedSha = stage6VerifyDownload(url, adminToken, fixture)
    stage6ForeignRefusal(url, foreignToken, adminToken)
    println("STAGE6_ARCHIVE_DRIVER PASS mode=live reportId=$STAGE6_REPORT_ID requests=3 downloadedSha256=$downloadedSha fixtureBytes=$STAGE6_FIXTURE_SIZE internalMarkerReportId=$STAGE6_ORIGINAL_REPORT_ID")
}

fun main() {
    val fixture = stage6Fixture()
    when (System.getenv("SVO_STAGE6_MODE")?.lowercase() ?: "mock") {
        "mock" -> stage6Mock(fixture)
        "live" -> stage6Live(fixture)
        else -> error("SVO_STAGE6_MODE must be mock or live")
    }
}
