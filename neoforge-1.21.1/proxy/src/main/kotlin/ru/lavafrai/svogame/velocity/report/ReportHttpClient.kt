package ru.lavafrai.svogame.velocity.report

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
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrl
import ru.lavafrai.svogame.shared.models.configs.SvoVelocityConfig
import ru.lavafrai.svogame.shared.models.report.ReportArchiveStatus
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import java.io.IOException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ReportRetryPolicy(
    val attempts: Int = 3,
    val initialDelayMillis: Long = 250L,
) {
    init {
        require(attempts >= 1)
        require(initialDelayMillis >= 0L)
    }
}

/** Asynchronous OkHttp transport for the actual svogame-auth report contract. */
class ReportHttpClient(
    private val configHolder: VelocityConfigHolder,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = true
    },
    private val retryPolicy: ReportRetryPolicy = ReportRetryPolicy(),
) : ReportDelivery, ReportDeliveryUpdateClient, ReportRecordTickClient, ReportArchiveStatusClient {
    private val baseClient = OkHttpClient.Builder()
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    override suspend fun deliver(report: ReportSubmission): ReportDeliveryResult {
        val config = configHolder.config
        if (config.backendBaseUrl.isBlank() || config.backendToken.isBlank()) {
            return ReportDeliveryResult.Failed(ReportDeliveryError.UNAVAILABLE)
        }
        val url = try {
            (config.backendBaseUrl.trimEnd('/') + "/api/reports").toHttpUrl()
        } catch (_: Exception) {
            return ReportDeliveryResult.Failed(ReportDeliveryError.UNAVAILABLE)
        }
        val wire = try {
            CreateReportWire.from(report)
        } catch (_: Exception) {
            return ReportDeliveryResult.Failed(ReportDeliveryError.REJECTED)
        }
        val body = try {
            json.encodeToString(wire)
        } catch (_: Exception) {
            return ReportDeliveryResult.Failed(ReportDeliveryError.REJECTED)
        }
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.backendToken}")
            .header("Accept", "application/json")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val reply = sendWithRetry(request, config)
            ?: return ReportDeliveryResult.Failed(ReportDeliveryError.UNDETERMINED)
        if (reply.status != 200) {
            return ReportDeliveryResult.Failed(
                if (isTemporary(reply.status)) ReportDeliveryError.UNDETERMINED
                else ReportDeliveryError.REJECTED
            )
        }
        val receipt = try {
            decodeSavedResponse(reply.body, report)
        } catch (_: Exception) {
            return ReportDeliveryResult.Failed(ReportDeliveryError.UNDETERMINED)
        }
        return ReportDeliveryResult.Stored(receipt)
    }

    override suspend fun updateDelivery(
        reportId: UUID,
        role: ReportCheckRole,
        playerUuid: UUID,
        result: ReportCheckResult,
    ): ReportUpdateResult {
        val normalized = result.normalized()
        val config = configHolder.config
        if (config.backendBaseUrl.isBlank() || config.backendToken.isBlank()) {
            return ReportUpdateResult.UNDETERMINED
        }
        val url = try {
            ("${config.backendBaseUrl.trimEnd('/')}/api/reports/$reportId/checks/${role.wire}/delivery")
                .toHttpUrl()
        } catch (_: Exception) {
            return ReportUpdateResult.UNDETERMINED
        }
        val wire = UpdateDeliveryWireRequest(
            status = normalized.status.wire,
            checkId = normalized.checkId?.toString(),
            failureReason = normalized.failureReason,
        )
        val body = try {
            json.encodeToString(wire)
        } catch (_: Exception) {
            return ReportUpdateResult.REJECTED
        }
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.backendToken}")
            .header("Accept", "application/json")
            .put(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val reply = sendWithRetry(request, config) ?: return ReportUpdateResult.UNDETERMINED
        if (reply.status == 409) return ReportUpdateResult.CONFLICT
        if (reply.status != 200) {
            return if (isTemporary(reply.status)) ReportUpdateResult.UNDETERMINED
            else ReportUpdateResult.REJECTED
        }
        return try {
            decodeUpdateResponse(reply.body, role, playerUuid, normalized)
            ReportUpdateResult.SAVED
        } catch (_: Exception) {
            ReportUpdateResult.UNDETERMINED
        }
    }

    override suspend fun updateRecordTick(reportId: UUID, recordTick: Long): ReportUpdateResult {
        if (recordTick < 0L) return ReportUpdateResult.REJECTED
        val config = configHolder.config
        if (config.backendBaseUrl.isBlank() || config.backendToken.isBlank()) {
            return ReportUpdateResult.UNDETERMINED
        }
        val url = try {
            ("${config.backendBaseUrl.trimEnd('/')}/api/reports/$reportId/record-tick").toHttpUrl()
        } catch (_: Exception) {
            return ReportUpdateResult.UNDETERMINED
        }
        val body = json.encodeToString(UpdateRecordTickWireRequest(recordTick))
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.backendToken}")
            .header("Accept", "application/json")
            .put(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val reply = sendWithRetry(request, config) ?: return ReportUpdateResult.UNDETERMINED
        if (reply.status == 409) return ReportUpdateResult.CONFLICT
        if (reply.status != 200) {
            return if (isTemporary(reply.status)) ReportUpdateResult.UNDETERMINED
            else ReportUpdateResult.REJECTED
        }
        return try {
            val response = json.decodeFromString(ReportRecordTickWireResponse.serializer(), reply.body)
            require(response.reportId == reportId.toString())
            require(response.recordTick == recordTick)
            Instant.parse(response.updatedAt)
            ReportUpdateResult.SAVED
        } catch (_: Exception) {
            ReportUpdateResult.UNDETERMINED
        }
    }

    override suspend fun updateArchiveStatus(
        reportId: UUID,
        status: ReportArchiveStatus,
        error: String?,
    ): ReportUpdateResult {
        require(status != ReportArchiveStatus.READY) { "Clients must never mark an archive READY" }
        val config = configHolder.config
        if (config.backendBaseUrl.isBlank() || config.backendToken.isBlank()) {
            return ReportUpdateResult.UNDETERMINED
        }
        val url = try {
            ("${config.backendBaseUrl.trimEnd('/')}/api/reports/$reportId/archive").toHttpUrl()
        } catch (_: Exception) {
            return ReportUpdateResult.UNDETERMINED
        }
        val wire = UpdateArchiveWireRequest(
            status = status.name,
            error = sanitizeReportText(error, 4_000),
            storageKey = null,
        )
        val body = json.encodeToString(wire)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.backendToken}")
            .header("Accept", "application/json")
            .put(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val reply = sendWithRetry(request, config) ?: return ReportUpdateResult.UNDETERMINED
        if (reply.status == 409) return ReportUpdateResult.CONFLICT
        if (reply.status != 200) {
            return if (isTemporary(reply.status)) ReportUpdateResult.UNDETERMINED
            else ReportUpdateResult.REJECTED
        }
        return try {
            val response = json.decodeFromString(ReportArchiveWireResponse.serializer(), reply.body)
            require(response.status == status.name && !response.ready)
            require(sanitizeReportText(response.error, 4_000) == wire.error)
            Instant.parse(response.updatedAt)
            ReportUpdateResult.SAVED
        } catch (_: Exception) {
            ReportUpdateResult.UNDETERMINED
        }
    }

    // Claim exactly once. A lost claim response must never replay a punishment.
    internal suspend fun processPunishment(enact: suspend (PunishmentJob) -> PunishmentReceipt): Boolean {
        val config = configHolder.config
        if (config.backendBaseUrl.isBlank() || config.backendToken.isBlank()) return false
        val base = (config.backendBaseUrl.trimEnd('/') + "/api/reports/punishments").toHttpUrl()
        require(base.isHttps || base.host == "127.0.0.1" || base.host == "::1")
        fun request(suffix: String) = Request.Builder().url("$base/$suffix")
            .header("Authorization", "Bearer " + config.backendToken)
        val claim = request("claim").post("{}".toRequestBody(JSON_MEDIA_TYPE)).build()
        val reply = execute(claim, baseClient)
        if (reply.status == 204) return false
        check(reply.status == 200) { "Punishment claim HTTP " + reply.status }
        val job = json.decodeFromString<PunishmentJob>(reply.body)
        val id = UUID.fromString(job.id)
        val receipt = enact(job)
        val result = request("$id/result").put(json.encodeToString(receipt).toRequestBody(JSON_MEDIA_TYPE)).build()
        // Retries submit only the result, never the action itself.
        val ack = sendWithRetry(result, config)
        check(ack?.status == 200) { "Could not acknowledge punishment $id" }
        return true
    }

    private suspend fun sendWithRetry(request: Request, config: SvoVelocityConfig): HttpReply? {
        val client = baseClient.newBuilder()
            .connectTimeout(config.timeouts.backendConnectSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(config.timeouts.backendReadSeconds.toLong(), TimeUnit.SECONDS)
            .writeTimeout(config.timeouts.backendWriteSeconds.toLong(), TimeUnit.SECONDS)
            .build()
        var attempt = 0
        while (true) {
            attempt++
            val reply = try {
                execute(request, client)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (reply != null && !isTemporary(reply.status)) return reply
            if (attempt >= retryPolicy.attempts) return reply
            delay(retryPolicy.initialDelayMillis * attempt)
        }
    }

    private suspend fun execute(request: Request, client: OkHttpClient): HttpReply =
        suspendCancellableCoroutine { continuation ->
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

    private fun decodeSavedResponse(body: String, report: ReportSubmission): ReportStoredReceipt {
        val response = json.decodeFromString(ReportSavedWire.serializer(), body)
        require(response.id == report.reportId.toString())
        require(response.matchId == report.matchId.toString())
        require(Instant.parse(response.submittedAt) == report.submittedAt)
        require(response.recordTick == null || response.recordTick >= 0L)
        // A null creation remains idempotent after a later record-tick PUT. A supplied tick is immutable.
        require(report.recordingTick == null || response.recordTick == report.recordingTick)
        require(response.archiveStatus.isNotBlank())
        val expectedPlayers = mapOf(
            ReportCheckRole.REPORTER to report.reporter.uuid,
            ReportCheckRole.REPORTED to report.target.uuid,
        )
        require(response.checks.size == expectedPlayers.size)
        val checks = response.checks.map { check ->
            val role = requireNotNull(ReportCheckRole.fromWire(check.role))
            val playerUuid = parseCanonicalUuid(check.playerUuid)
            require(expectedPlayers[role] == playerUuid)
            val status = requireNotNull(ReportCheckStatus.fromWire(check.deliveryStatus))
            val checkId = check.checkId?.let(::parseCanonicalUuid)
            require(validCheckId(status, checkId))
            ReportCheckState(
                role = role,
                playerUuid = playerUuid,
                checkId = checkId,
                deliveryStatus = status,
                failureReason = sanitizeReportText(check.failureReason, 4_000),
                updatedAt = Instant.parse(check.updatedAt),
            )
        }
        require(checks.map { it.role }.toSet() == expectedPlayers.keys)
        return ReportStoredReceipt(
            reportId = parseCanonicalUuid(response.id),
            matchId = parseCanonicalUuid(response.matchId),
            submittedAt = Instant.parse(response.submittedAt),
            recordTick = response.recordTick,
            archiveStatus = response.archiveStatus,
            checks = checks,
        )
    }

    private fun decodeUpdateResponse(
        body: String,
        role: ReportCheckRole,
        playerUuid: UUID,
        expected: ReportCheckResult,
    ) {
        val response = json.decodeFromString(ReportCheckWire.serializer(), body)
        require(response.role == role.wire)
        require(parseCanonicalUuid(response.playerUuid) == playerUuid)
        require(ReportCheckStatus.fromWire(response.deliveryStatus) == expected.status)
        require(response.checkId?.let(::parseCanonicalUuid) == expected.checkId)
        require(sanitizeReportText(response.failureReason, 4_000) == expected.failureReason)
        Instant.parse(response.updatedAt)
    }

    private fun validCheckId(status: ReportCheckStatus, checkId: UUID?): Boolean = when (status.idRule) {
        ReportCheckStatus.CheckIdRule.REQUIRED -> checkId != null
        ReportCheckStatus.CheckIdRule.FORBIDDEN -> checkId == null
        ReportCheckStatus.CheckIdRule.OPTIONAL -> true
    }

    private fun parseCanonicalUuid(value: String): UUID {
        val parsed = UUID.fromString(value)
        require(value == parsed.toString()) { "UUID must be canonical lowercase" }
        return parsed
    }

    private fun isTemporary(status: Int): Boolean = status == 408 || status == 429 || status >= 500

    internal companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

private data class HttpReply(val status: Int, val body: String)

@Serializable
private data class ReportPlayerWire(
    val uuid: String,
    val name: String,
    val team: String,
) {
    companion object
}

@Serializable
private data class CreateReportWire(
    val reportId: String,
    val matchId: String,
    val reporter: ReportPlayerWire,
    val reported: ReportPlayerWire,
    val map: String,
    val mode: String,
    val reason: String,
    val submittedAt: String,
    val recordTick: Long?,
) {
    companion object {
        fun from(report: ReportSubmission) = CreateReportWire(
            reportId = report.reportId.toString(),
            matchId = report.matchId.toString(),
            reporter = ReportPlayerWire.from(report.reporter),
            reported = ReportPlayerWire.from(report.target),
            map = requiredWireText(report.mapId, 128),
            mode = requiredWireText(report.modeId, 128),
            reason = requiredWireText(report.reason, 4_000),
            submittedAt = REPORT_INSTANT_FORMAT.format(report.submittedAt),
            recordTick = report.recordingTick,
        )
    }
}

private fun ReportPlayerWire.Companion.from(participant: ReportParticipant) = ReportPlayerWire(
    uuid = participant.uuid.toString(),
    name = requiredWireText(participant.username, 64),
    team = requiredWireText(participant.teamId, 64),
)

@Serializable
private data class ReportCheckWire(
    val role: String,
    val playerUuid: String,
    val checkId: String?,
    val deliveryStatus: String,
    val failureReason: String?,
    val updatedAt: String,
)

@Serializable
private data class ReportSavedWire(
    val id: String,
    val matchId: String,
    val submittedAt: String,
    val recordTick: Long?,
    val archiveStatus: String,
    val checks: List<ReportCheckWire>,
)

@Serializable
private data class UpdateDeliveryWireRequest(
    val status: String,
    val checkId: String?,
    val failureReason: String?,
)

@Serializable
private data class UpdateRecordTickWireRequest(
    val recordTick: Long,
)

@Serializable
private data class ReportRecordTickWireResponse(
    val reportId: String,
    val recordTick: Long,
    val updatedAt: String,
)

@Serializable
private data class UpdateArchiveWireRequest(
    val status: String,
    val error: String?,
    val storageKey: String?,
)

@Serializable
private data class ReportArchiveWireResponse(
    val status: String,
    val ready: Boolean,
    val error: String?,
    val updatedAt: String,
)

private fun requiredWireText(value: String, maxBytes: Int): String {
    val normalized = value.trim()
    require(normalized.isNotEmpty())
    require(normalized.toByteArray(Charsets.UTF_8).size <= maxBytes)
    return normalized
}
