package ru.lavafrai.svogame.velocity.report

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.report.ReportArchiveStatus
import ru.lavafrai.svogame.shared.models.report.ReportRecordingRequest
import ru.lavafrai.svogame.shared.models.report.ReportRecordingResponse
import ru.lavafrai.svogame.shared.models.report.ReportRecordingStatus
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.velocity.connector.channel.MessageChannel
import ru.lavafrai.svogame.velocity.connector.channel.redis.RedisMessageChannel
import ru.lavafrai.svogame.velocity.util.JedisConnectionHolder
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import java.time.Instant
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds

/** Redis transport for game-server-only recording/export APIs. No server mod classes load in Velocity. */
class RedisReportRecordingClient(
    private val configHolder: VelocityConfigHolder,
    private val json: Json,
    private val channel: MessageChannel,
    private val attempts: Int = 2,
) : ReportRecordingPositionProvider, ReportReplayMarker, ReportArchiveStarter {
    constructor(
        jedisHolder: JedisConnectionHolder,
        configHolder: VelocityConfigHolder,
        scope: CoroutineScope,
        logger: Logger,
        json: Json,
    ) : this(
        configHolder,
        json,
        RedisMessageChannel(jedisHolder, configHolder, scope, logger, emptyList()),
    )

    init {
        require(attempts >= 1)
    }

    override suspend fun capture(
        matchId: UUID,
        reportId: UUID,
        submittedAt: Instant,
    ): ReportRecordingPosition? {
        val request = ReportRecordingRequest(
            requestId = reportId.toString(),
            reportId = reportId.toString(),
            matchId = matchId.toString(),
            submittedAt = REPORT_INSTANT_FORMAT.format(submittedAt),
        )
        val response = send(RedisPaths.REPORT_RECORDING_CAPTURE_REQUEST,
            RedisPaths.REPORT_RECORDING_CAPTURE_RESPONSE, request) ?: return null
        return position(response, request)
    }

    override suspend fun lookup(matchId: UUID, reportId: UUID): ReportRecordingPosition? {
        val request = ReportRecordingRequest(
            requestId = reportId.toString(),
            reportId = reportId.toString(),
            matchId = matchId.toString(),
            lookup = true,
        )
        val response = send(RedisPaths.REPORT_RECORDING_CAPTURE_REQUEST,
            RedisPaths.REPORT_RECORDING_CAPTURE_RESPONSE, request) ?: return null
        return position(response, request)
    }

    override suspend fun confirmAccepted(report: ReportSubmission): ReportReplayMarkerResult =
        confirmAcceptedWithPosition(report).result

    override suspend fun confirmAcceptedWithPosition(report: ReportSubmission): ReportReplayConfirmation {
        val request = ReportRecordingRequest(
            requestId = report.reportId.toString(),
            reportId = report.reportId.toString(),
            matchId = report.matchId.toString(),
            recordingId = report.recordingId,
            tick = report.recordingTick,
        )
        val response = send(RedisPaths.REPORT_RECORDING_MARK_REQUEST,
            RedisPaths.REPORT_RECORDING_MARK_RESPONSE, request)
            ?: return ReportReplayConfirmation(ReportReplayMarkerResult.UNAVAILABLE, null)
        if (!matches(response, request)) {
            return ReportReplayConfirmation(ReportReplayMarkerResult.REJECTED, null)
        }
        val position = position(response, request, requireCaptured = false)
        val result = when (response.status) {
            ReportRecordingStatus.MARKED, ReportRecordingStatus.ALREADY_MARKED ->
                ReportReplayMarkerResult.CONFIRMED
            ReportRecordingStatus.SOURCE_CLOSED -> ReportReplayMarkerResult.SOURCE_CLOSED
            ReportRecordingStatus.UNAVAILABLE -> ReportReplayMarkerResult.UNAVAILABLE
            else -> ReportReplayMarkerResult.REJECTED
        }
        if ((result == ReportReplayMarkerResult.CONFIRMED ||
                result == ReportReplayMarkerResult.SOURCE_CLOSED) && position == null
        ) {
            return ReportReplayConfirmation(ReportReplayMarkerResult.REJECTED, null)
        }
        return ReportReplayConfirmation(result, position)
    }

    override suspend fun startExport(report: ReportSubmission): ReportRecordingStatus {
        val recordingId = report.recordingId ?: return ReportRecordingStatus.UNAVAILABLE
        val tick = report.recordingTick ?: return ReportRecordingStatus.UNAVAILABLE
        val request = ReportRecordingRequest(
            requestId = report.reportId.toString(),
            reportId = report.reportId.toString(),
            matchId = report.matchId.toString(),
            recordingId = recordingId,
            tick = tick,
        )
        val response = send(RedisPaths.REPORT_RECORDING_EXPORT_REQUEST,
            RedisPaths.REPORT_RECORDING_EXPORT_RESPONSE, request)
            ?: return ReportRecordingStatus.UNAVAILABLE
        if (!matches(response, request) || response.recordingId != recordingId || response.tick != tick) {
            return ReportRecordingStatus.REJECTED
        }
        return response.status
    }

    override suspend fun abandonExport(
        report: ReportSubmission,
        status: ReportArchiveStatus,
    ): ReportRecordingStatus {
        val abandonStatus = when (status) {
            ReportArchiveStatus.FAILED -> ReportRecordingStatus.FAILED
            ReportArchiveStatus.UNAVAILABLE -> ReportRecordingStatus.UNAVAILABLE
            else -> throw IllegalArgumentException("Only FAILED or UNAVAILABLE can abandon an export")
        }
        val request = ReportRecordingRequest(
            requestId = report.reportId.toString(),
            reportId = report.reportId.toString(),
            matchId = report.matchId.toString(),
            recordingId = report.recordingId,
            tick = report.recordingTick,
            abandon = true,
            abandonStatus = abandonStatus,
        )
        val response = send(RedisPaths.REPORT_RECORDING_MARK_REQUEST,
            RedisPaths.REPORT_RECORDING_MARK_RESPONSE, request)
            ?: return ReportRecordingStatus.UNAVAILABLE
        if (!matches(response, request) ||
            request.recordingId != null && response.recordingId != request.recordingId ||
            request.tick != null && response.tick != request.tick
        ) {
            return ReportRecordingStatus.REJECTED
        }
        return response.status
    }

    private fun position(
        response: ReportRecordingResponse,
        request: ReportRecordingRequest,
        requireCaptured: Boolean = true,
    ): ReportRecordingPosition? {
        if (!matches(response, request) || requireCaptured && response.status != ReportRecordingStatus.CAPTURED) return null
        if (request.recordingId != null && response.recordingId != request.recordingId) return null
        if (request.tick != null && response.tick != request.tick) return null
        val recordingId = response.recordingId ?: return null
        val tick = response.tick ?: return null
        if (!canonicalUuid(recordingId) || tick < 0L) return null
        return ReportRecordingPosition(recordingId, tick)
    }

    private suspend fun send(
        requestTopic: String,
        responseTopic: String,
        request: ReportRecordingRequest,
    ): ReportRecordingResponse? {
        val payload = try {
            json.encodeToString(request)
        } catch (_: Exception) {
            return null
        }
        val timeout = configHolder.config.timeouts.redisReadMs.toLong().milliseconds
        var attempt = 0
        while (attempt < attempts) {
            attempt++
            val text = try {
                channel.requestResponse(
                    requestTopic,
                    RedisPaths.reply(responseTopic, request.requestId),
                    payload,
                    timeout,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (text != null) {
                return try {
                    json.decodeFromString(ReportRecordingResponse.serializer(), text)
                } catch (_: Exception) {
                    null
                }
            }
            if (attempt < attempts) delay(25L * attempt)
        }
        return null
    }

    private fun matches(response: ReportRecordingResponse, request: ReportRecordingRequest): Boolean =
        response.requestId == request.requestId && response.reportId == request.reportId &&
            response.matchId == request.matchId

    private fun canonicalUuid(value: String): Boolean = try {
        UUID.fromString(value).toString() == value
    } catch (_: Exception) {
        false
    }
}
