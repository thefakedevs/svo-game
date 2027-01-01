package ru.lavafrai.svogame.shared.models.report

import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** Opaque recorder-specific capture handle. It never crosses the Redis boundary. */
data class ReportRecordingCapture(
    val handle: Any,
    val recordingId: UUID,
    val tick: Long,
)

/** Implemented by the game module's optional Neoplay reflection adapter and by isolated tests. */
interface ReportRecorderAccess {
    fun capture(reportId: String): ReportRecordingCapture
    fun mark(capture: ReportRecordingCapture): ReportRecordingStatus
    /** Obtained at first capture, while the original recorder is still reachable. */
    fun output(capture: ReportRecordingCapture): CompletableFuture<*>
}

/**
 * Server-thread-confined report state. Active pending work and completed result history are bounded
 * independently. Completed captures release recorder handles first; original output is retained only
 * for retryable results, while READY repeats use the verified sidecar and immutable result.
 */
class ReportRecordingSession(
    private val clock: () -> Instant = Instant::now,
    private val retention: Duration = Duration.ofMinutes(10L),
    private val maxCaptures: Int = 256,
    private val resultRetention: Duration = Duration.ofHours(1L),
) {
    private var active: ActiveRecording? = null
    private val captures = mutableMapOf<String, StoredCapture>()
    private val history = linkedMapOf<String, StoredCapture>()

    init {
        require(!retention.isNegative && !retention.isZero)
        require(!resultRetention.isNegative && !resultRetention.isZero && resultRetention >= retention)
        require(maxCaptures > 0)
    }

    fun start(name: String, recorder: ReportRecorderAccess) {
        require(name.isNotBlank())
        releaseAndEvict()
        active = ActiveRecording(name, recorder)
    }

    fun stop() {
        active = null
    }

    fun capture(request: ReportRecordingRequest): ReportRecordingResponse {
        if (!validCommon(request) || request.submittedAt == null || !validInstant(request.submittedAt)) {
            return response(request, ReportRecordingStatus.REJECTED)
        }
        releaseAndEvict()
        find(request.reportId)?.let { existing ->
            if (existing.matchId != request.matchId) return response(request, ReportRecordingStatus.REJECTED)
            return response(request, ReportRecordingStatus.CAPTURED, existing.capture)
        }
        val submittedAt = Instant.parse(request.submittedAt)
        val age = Duration.between(submittedAt, clock())
        if (age.isNegative || age > retention || captures.size >= maxCaptures) {
            return response(request, ReportRecordingStatus.UNAVAILABLE)
        }
        val current = active
        if (current == null || current.name != matchName(request)) {
            return response(request, ReportRecordingStatus.UNAVAILABLE)
        }
        return try {
            val capture = current.recorder.capture(request.reportId)
            val output = current.recorder.output(capture)
            captures[request.reportId] = StoredCapture(request.matchId, capture, output, clock())
            response(request, ReportRecordingStatus.CAPTURED, capture)
        } catch (_: Exception) {
            response(request, ReportRecordingStatus.UNAVAILABLE)
        } catch (_: LinkageError) {
            response(request, ReportRecordingStatus.UNAVAILABLE)
        }
    }

    /** Read-only recovery of an earlier position. This method never calls recorder.capture/output. */
    fun lookup(request: ReportRecordingRequest): ReportRecordingResponse {
        if (!validCommon(request)) return response(request, ReportRecordingStatus.REJECTED)
        releaseAndEvict()
        val existing = find(request.reportId)
            ?: return response(request, ReportRecordingStatus.UNAVAILABLE)
        if (existing.matchId != request.matchId) return response(request, ReportRecordingStatus.REJECTED)
        return response(request, ReportRecordingStatus.CAPTURED, existing.capture)
    }

    fun mark(request: ReportRecordingRequest): ReportRecordingResponse {
        if (!validCommon(request) || !validOptionalUuid(request.recordingId) ||
            request.tick != null && request.tick < 0L
        ) {
            return response(request, ReportRecordingStatus.REJECTED)
        }
        releaseAndEvict()
        val existing = find(request.reportId)
            ?: return response(request, ReportRecordingStatus.REJECTED)
        val capture = existing.capture
        if (!matchesCapture(existing, request, capture)) {
            return response(request, ReportRecordingStatus.REJECTED, capture)
        }
        if (request.reportId in history) {
            val status = if (existing.exportAttempt?.result?.completedStatus() == ReportRecordingStatus.READY) {
                ReportRecordingStatus.ALREADY_MARKED
            } else {
                existing.markerStatus
            }
            return response(request, status, capture)
        }
        val current = active
        if (current == null || current.name != matchName(request)) {
            existing.confirmed = true
            existing.markerStatus = ReportRecordingStatus.SOURCE_CLOSED
            return response(request, ReportRecordingStatus.SOURCE_CLOSED, capture)
        }
        return try {
            val status = current.recorder.mark(capture)
            if (status !in setOf(
                    ReportRecordingStatus.MARKED,
                    ReportRecordingStatus.ALREADY_MARKED,
                    ReportRecordingStatus.SOURCE_CLOSED,
                )
            ) {
                response(request, ReportRecordingStatus.REJECTED, capture)
            } else {
                existing.confirmed = true
                existing.markerStatus = status
                response(request, status, capture)
            }
        } catch (_: Exception) {
            response(request, ReportRecordingStatus.REJECTED, capture)
        } catch (_: LinkageError) {
            response(request, ReportRecordingStatus.REJECTED, capture)
        }
    }

    /** Returns the original output future and deduplicates pending/ready exports by report ID. */
    fun prepareExport(request: ReportRecordingRequest): ReportRecordingExportPreparation {
        if (!validCommon(request) || !validNullableUuid(request.recordingId) ||
            request.tick == null || request.tick < 0L
        ) {
            return preparation(request, ReportRecordingStatus.REJECTED, null)
        }
        releaseAndEvict()
        val existing = find(request.reportId)
            ?: return preparation(request, ReportRecordingStatus.UNAVAILABLE, null)
        val capture = existing.capture
        if (!existing.confirmed || !matchesCapture(existing, request, capture)) {
            return ReportRecordingExportPreparation(response(request, ReportRecordingStatus.REJECTED, capture), null)
        }
        val fromHistory = request.reportId in history
        existing.exportAttempt?.let { attempt ->
            val completed = attempt.result.completedStatus()
            if (completed == null || completed == ReportRecordingStatus.PROCESSING ||
                completed == ReportRecordingStatus.PENDING || completed == ReportRecordingStatus.READY
            ) {
                return preparation(request, completed ?: ReportRecordingStatus.PENDING, attempt)
            }
            if (!fromHistory) {
                // FAILED/UNAVAILABLE/UNDETERMINED may be retried with the same IDs and output.
            }
        }
        val result = CompletableFuture<ReportRecordingResponse>()
        val export = ReportRecordingExport(
            request = request,
            capture = capture,
            output = existing.output,
            result = result,
            markerStatus = existing.markerStatus,
        )
        existing.exportAttempt = export
        if (fromHistory) {
            history.remove(request.reportId)
            captures[request.reportId] = existing
        }
        return preparation(request, ReportRecordingStatus.PENDING, export)
    }

    /** Finishes a confirmed position without export, releasing its active slot after tick/status conflicts. */
    fun abandon(request: ReportRecordingRequest, status: ReportRecordingStatus): ReportRecordingResponse {
        require(status == ReportRecordingStatus.FAILED || status == ReportRecordingStatus.UNAVAILABLE)
        if (!validCommon(request) || !validOptionalUuid(request.recordingId) ||
            request.tick != null && request.tick < 0L
        ) {
            return response(request, ReportRecordingStatus.REJECTED)
        }
        releaseAndEvict()
        val existing = find(request.reportId)
            ?: return response(request, ReportRecordingStatus.REJECTED)
        val capture = existing.capture
        if (!matchesCapture(existing, request, capture)) {
            return response(request, ReportRecordingStatus.REJECTED, capture)
        }
        if (request.reportId in history) return response(request, existing.markerStatus, capture)
        existing.confirmed = true
        existing.markerStatus = status
        val result = CompletableFuture.completedFuture(response(request, status, capture))
        existing.exportAttempt = ReportRecordingExport(
            request = request,
            capture = capture,
            output = existing.output,
            result = result,
            markerStatus = status,
            submitted = true,
            state = status,
        )
        releaseCompleted()
        return response(request, status, capture)
    }

    /** Active pending count to bounded completed-history count, for isolated lifecycle tests. */
    fun stateCounts(): Pair<Int, Int> = captures.size to history.size

    private fun find(reportId: String): StoredCapture? = captures[reportId] ?: history[reportId]

    private fun matchesCapture(
        existing: StoredCapture,
        request: ReportRecordingRequest,
        capture: ReportRecordingCapture,
    ): Boolean = existing.matchId == request.matchId &&
        (request.recordingId == null || request.recordingId == capture.recordingId.toString()) &&
        (request.tick == null || request.tick == capture.tick)

    private fun releaseAndEvict() {
        releaseCompleted()
        val now = clock()
        captures.entries.removeIf { (_, stored) ->
            !stored.confirmed && Duration.between(stored.createdAt, now) >= retention
        }
        history.entries.removeIf { (_, stored) ->
            val completedAt = stored.completedAt
            completedAt != null && Duration.between(completedAt, now) >= resultRetention
        }
    }

    private fun releaseCompleted() {
        val iterator = captures.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val attempt = entry.value.exportAttempt
            if (attempt == null || !attempt.result.isDone) continue
            val stored = entry.value
            stored.completedAt = clock()
            stored.sanitizeCompleted(attempt)
            history[entry.key] = stored
            iterator.remove()
        }
        while (history.size > maxCaptures) {
            val oldest = history.entries.firstOrNull() ?: break
            history.remove(oldest.key)
        }
    }

    private fun validCommon(request: ReportRecordingRequest): Boolean =
        validUuid(request.requestId) && validUuid(request.reportId) && validUuid(request.matchId)

    private fun validNullableUuid(value: String?): Boolean = value != null && validUuid(value)
    private fun validOptionalUuid(value: String?): Boolean = value == null || validUuid(value)

    private fun validUuid(value: String): Boolean = try {
        UUID.fromString(value).toString() == value
    } catch (_: Exception) {
        false
    }

    private fun validInstant(value: String): Boolean = try {
        Instant.parse(value)
        true
    } catch (_: Exception) {
        false
    }

    private fun matchName(request: ReportRecordingRequest) = "match-${request.matchId}"

    private fun response(
        request: ReportRecordingRequest,
        status: ReportRecordingStatus,
        capture: ReportRecordingCapture? = null,
    ) = ReportRecordingResponse(
        requestId = request.requestId,
        reportId = request.reportId,
        matchId = request.matchId,
        status = status,
        recordingId = capture?.recordingId?.toString() ?: request.recordingId,
        tick = capture?.tick ?: request.tick,
    )

    private fun preparation(
        request: ReportRecordingRequest,
        status: ReportRecordingStatus,
        export: ReportRecordingExport?,
    ) = ReportRecordingExportPreparation(
        response(request, status, export?.capture),
        export,
    )

    private fun CompletableFuture<ReportRecordingResponse>.completedStatus(): ReportRecordingStatus? =
        if (!isDone) null else join().status

    private data class ActiveRecording(val name: String, val recorder: ReportRecorderAccess)
    private data class StoredCapture(
        val matchId: String,
        var capture: ReportRecordingCapture,
        var output: CompletableFuture<*>,
        val createdAt: Instant,
        var confirmed: Boolean = false,
        var markerStatus: ReportRecordingStatus = ReportRecordingStatus.UNAVAILABLE,
        var exportAttempt: ReportRecordingExport? = null,
        var completedAt: Instant? = null,
    ) {
        fun sanitizeCompleted(attempt: ReportRecordingExport) {
            val sanitized = ReportRecordingCapture(Unit, capture.recordingId, capture.tick)
            capture = sanitized
            attempt.capture = sanitized
            if (attempt.result.isDone && attempt.result.join().status == ReportRecordingStatus.READY) {
                val empty = CompletableFuture.completedFuture(null)
                output = empty
                attempt.output = empty
            }
        }
    }
}
