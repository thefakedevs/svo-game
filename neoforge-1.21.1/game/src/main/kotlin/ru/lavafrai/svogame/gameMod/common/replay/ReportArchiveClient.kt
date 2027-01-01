package ru.lavafrai.svogame.gameMod.common.replay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrl
import ru.lavafrai.svogame.shared.models.configs.ReportArchiveSettings
import ru.lavafrai.svogame.shared.models.report.ReportArchiveStatus
import ru.lavafrai.svogame.shared.models.report.ReportArchiveUploadResult
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Local file and identifiers used only on the game host. This type is never serialized to Redis. */
data class ReportArchiveUpload(
    val reportId: UUID,
    val matchId: UUID,
    val recordingId: UUID,
    val recordTick: Long,
    val path: Path,
    val sha256: String,
    val sizeBytes: Long,
)

interface ReportArchiveClient {
    suspend fun processing(reportId: UUID): ReportArchiveUploadResult
    suspend fun unavailable(reportId: UUID, reason: String): ReportArchiveUploadResult
    suspend fun failed(reportId: UUID, reason: String): ReportArchiveUploadResult
    suspend fun upload(archive: ReportArchiveUpload): ReportArchiveUploadResult
}

/** Dedicated game-host uploader for the A-stage archive contract. */
class OkHttpReportArchiveClient(
    private val settings: ReportArchiveSettings,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = true },
) : ReportArchiveClient {
    private val baseClient = OkHttpClient.Builder()
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    override suspend fun processing(reportId: UUID): ReportArchiveUploadResult =
        updateStatus(reportId, ReportArchiveStatus.PROCESSING, null)

    override suspend fun unavailable(reportId: UUID, reason: String): ReportArchiveUploadResult =
        updateStatus(reportId, ReportArchiveStatus.UNAVAILABLE, reason)

    override suspend fun failed(reportId: UUID, reason: String): ReportArchiveUploadResult =
        updateStatus(reportId, ReportArchiveStatus.FAILED, reason)

    override suspend fun upload(archive: ReportArchiveUpload): ReportArchiveUploadResult {
        if (!settings.enabled || settings.backendBaseUrl.isBlank() || settings.backendToken.isBlank()) {
            return ReportArchiveUploadResult.REJECTED
        }
        if (archive.recordTick < 0L || !SHA256_REGEX.matches(archive.sha256) ||
            !Files.isRegularFile(archive.path) || Files.size(archive.path) <= 0L ||
            Files.size(archive.path) > MAX_ARCHIVE_BYTES || Files.size(archive.path) != archive.sizeBytes ||
            sha256File(archive.path) != archive.sha256
        ) {
            return ReportArchiveUploadResult.REJECTED
        }
        val url = try {
            ("${settings.backendBaseUrl.trimEnd('/')}/api/reports/${archive.reportId}/archive/content")
                .toHttpUrl()
        } catch (_: Exception) {
            return ReportArchiveUploadResult.UNDETERMINED
        }
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${settings.backendToken}")
            .header("Accept", "application/json")
            .header("X-Match-Id", archive.matchId.toString())
            .header("X-Recording-Id", archive.recordingId.toString())
            .header("X-Record-Tick", archive.recordTick.toString())
            .header("X-Archive-Sha256", archive.sha256)
            .put(archive.path.toFile().asRequestBody(ZIP_MEDIA_TYPE))
            .build()
        var attempt = 0
        while (attempt < settings.uploadAttempts) {
            attempt++
            val reply = try {
                execute(request)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (reply != null && !isTemporary(reply.status)) {
                if (reply.status == 409) return ReportArchiveUploadResult.CONFLICT
                if (reply.status != 200) return ReportArchiveUploadResult.REJECTED
                return try {
                    val response = json.decodeFromString(ArchiveContentResponse.serializer(), reply.body)
                    require(response.status == ReportArchiveStatus.READY.name && response.ready)
                    Instant.parse(response.updatedAt)
                    ReportArchiveUploadResult.SAVED
                } catch (_: Exception) {
                    ReportArchiveUploadResult.UNDETERMINED
                }
            }
            if (attempt < settings.uploadAttempts) delay(250L * attempt)
        }
        // A lost response is not proof of failure and must never roll back a possible READY.
        return ReportArchiveUploadResult.UNDETERMINED
    }

    private suspend fun updateStatus(
        reportId: UUID,
        status: ReportArchiveStatus,
        error: String?,
    ): ReportArchiveUploadResult {
        require(status != ReportArchiveStatus.READY)
        if (!settings.enabled || settings.backendBaseUrl.isBlank() || settings.backendToken.isBlank()) {
            return ReportArchiveUploadResult.REJECTED
        }
        val url = try {
            ("${settings.backendBaseUrl.trimEnd('/')}/api/reports/$reportId/archive").toHttpUrl()
        } catch (_: Exception) {
            return ReportArchiveUploadResult.UNDETERMINED
        }
        val wire = ArchiveStatusRequest(status.name, sanitizeArchiveError(error), null)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${settings.backendToken}")
            .header("Accept", "application/json")
            .put(json.encodeToString(wire).toRequestBody(JSON_MEDIA_TYPE))
            .build()
        var attempt = 0
        while (attempt < settings.uploadAttempts) {
            attempt++
            val reply = try {
                execute(request)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (reply != null && !isTemporary(reply.status)) {
                if (reply.status == 409) return ReportArchiveUploadResult.CONFLICT
                if (reply.status != 200) return ReportArchiveUploadResult.REJECTED
                return try {
                    val response = json.decodeFromString(ArchiveStatusResponse.serializer(), reply.body)
                    require(response.status == status.name && !response.ready)
                    require(response.error == wire.error)
                    Instant.parse(response.updatedAt)
                    ReportArchiveUploadResult.SAVED
                } catch (_: Exception) {
                    ReportArchiveUploadResult.UNDETERMINED
                }
            }
            if (attempt < settings.uploadAttempts) delay(250L * attempt)
        }
        return ReportArchiveUploadResult.UNDETERMINED
    }

    private suspend fun execute(request: Request): HttpReply {
        val client = baseClient.newBuilder()
            .connectTimeout(settings.uploadTimeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(settings.uploadTimeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(settings.uploadTimeoutSeconds, TimeUnit.SECONDS)
            .build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use { HttpReply(it.code, it.body?.string().orEmpty()) }
                    }
                    if (continuation.isActive) continuation.resumeWith(result)
                }
            })
        }
    }

    private fun isTemporary(status: Int): Boolean = status == 408 || status == 429 || status >= 500

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val ZIP_MEDIA_TYPE = "application/zip".toMediaType()
        val SHA256_REGEX = Regex("[0-9a-f]{64}")
        const val MAX_ARCHIVE_BYTES = 256L * 1024L * 1024L
    }
}

private data class HttpReply(val status: Int, val body: String)

@Serializable
private data class ArchiveStatusRequest(
    val status: String,
    val error: String?,
    val storageKey: String?,
)

@Serializable
private data class ArchiveStatusResponse(
    val status: String,
    val ready: Boolean,
    val error: String?,
    val updatedAt: String,
)

@Serializable
private data class ArchiveContentResponse(
    val status: String,
    val ready: Boolean,
    val error: String?,
    val updatedAt: String,
)

internal fun sha256File(path: Path): String {
    val digest = MessageDigest.getInstance("SHA-256")
    Files.newInputStream(path).use { input ->
        val buffer = ByteArray(1024 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) digest.update(buffer, 0, read)
        }
    }
    return HexFormat.of().formatHex(digest.digest())
}

private fun sanitizeArchiveError(value: String?): String? {
    if (value == null) return null
    val cleaned = buildString(value.length) {
        for (char in value) append(if (Character.isISOControl(char)) ' ' else char)
    }.trim().take(1_000)
    return cleaned.ifEmpty { null }
}
