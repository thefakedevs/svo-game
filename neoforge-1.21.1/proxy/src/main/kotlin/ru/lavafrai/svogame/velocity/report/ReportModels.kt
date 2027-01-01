package ru.lavafrai.svogame.velocity.report

import ru.lavafrai.svogame.shared.models.report.ReportArchiveStatus
import ru.lavafrai.svogame.shared.models.report.ReportRecordingStatus
import java.time.Instant
import java.time.format.DateTimeFormatterBuilder
import java.util.UUID

internal val REPORT_INSTANT_FORMAT = DateTimeFormatterBuilder().appendInstant(6).toFormatter()

/** Immutable player identity captured for one report. */
data class ReportPlayer(
    val uuid: UUID,
    val username: String,
)

data class ReportParticipant(
    val uuid: UUID,
    val username: String,
    val teamId: String,
    val teamName: String,
)

/**
 * The complete storage boundary for 3.2. [recordingTick] is deliberately separate from UTC time:
 * Velocity does not invent a game-server tick when the recording transport cannot provide one.
 */
data class ReportSubmission(
    val reportId: UUID,
    val matchId: UUID,
    val reporter: ReportParticipant,
    val target: ReportParticipant,
    val mapId: String,
    val modeId: String,
    val reason: String,
    val submittedAt: Instant,
    val recordingTick: Long? = null,
    /** Internal recording identity for the future 4a marker boundary; never sent to the report API. */
    val recordingId: String? = null,
) {
    init {
        require(reason.isNotBlank()) { "Report reason must not be blank" }
        require(reporter.uuid != target.uuid) { "Self reports are not allowed" }
        require(teamIdsArePresent()) { "Both participants must have confirmed teams" }
        require(submittedAt.nano % 1_000 == 0) { "submittedAt must use PostgreSQL microsecond precision" }
        require(recordingTick == null || recordingTick >= 0L) { "recordTick must be non-negative" }
        require(recordingId == null || recordingId.isNotBlank()) { "recordingId must not be blank" }
    }

    private fun teamIdsArePresent() = reporter.teamId.isNotBlank() && target.teamId.isNotBlank()
}

interface ReportPlayerDirectory {
    fun findByUsername(username: String): ReportPlayer?
    fun findByUuid(uuid: UUID): ReportPlayer?
}

interface ReportRoleChecker {
    /** Returns false only for a confirmed non-member; absence/errors must throw. */
    suspend fun hasGroup(uuid: UUID, group: String): Boolean
}

enum class ReportDeliveryError {
    UNAVAILABLE,
    REJECTED,
    FAILED,
    /** The server may have committed the request, but no valid confirmation is available. */
    UNDETERMINED,
}

data class ReportStoredReceipt(
    val reportId: UUID,
    val matchId: UUID,
    val submittedAt: Instant,
    val recordTick: Long?,
    val archiveStatus: String,
    val checks: List<ReportCheckState>,
)

sealed interface ReportDeliveryResult {
    /** The adapter returns this only after the report is durably stored (or idempotently already stored). */
    data class Stored(val receipt: ReportStoredReceipt? = null) : ReportDeliveryResult
    data class Failed(val error: ReportDeliveryError) : ReportDeliveryResult
}

fun interface ReportDelivery {
    suspend fun deliver(report: ReportSubmission): ReportDeliveryResult
}

/** Stage 3.1 has no storage transport. It must never produce a false success or consume a limit. */
object UnavailableReportDelivery : ReportDelivery {
    override suspend fun deliver(report: ReportSubmission): ReportDeliveryResult =
        ReportDeliveryResult.Failed(ReportDeliveryError.UNAVAILABLE)
}

enum class ReportRejectionStatus {
    INVALID_REASON,
    COOLDOWN,
    NO_ACTIVE_MATCH,
    TARGET_NOT_FOUND,
    SELF_REPORT,
    REPORTER_NOT_IN_MATCH,
    TARGET_NOT_IN_MATCH,
    SPECTATOR,
    TEAM_UNCONFIRMED,
    DUPLICATE_TARGET,
    TARGET_ADMIN,
    ROLE_UNCONFIRMED,
    MATCH_CHANGED,
    PLAYER_LEFT,
    DELIVERY_NOT_SAVED,
    DELIVERY_UNDETERMINED,
}

sealed interface ReportOutcome {
    data class Accepted(
        val report: ReportSubmission,
        val receipt: ReportStoredReceipt? = null,
    ) : ReportOutcome
    data class Rejected(
        val status: ReportRejectionStatus,
        val report: ReportSubmission? = null,
        val retryAfterSeconds: Long? = null,
        val deliveryError: ReportDeliveryError? = null,
    ) : ReportOutcome
}

interface ReportClock {
    fun utcNow(): Instant
    fun monotonicNanos(): Long
}

object SystemReportClock : ReportClock {
    override fun utcNow(): Instant = Instant.now()
    override fun monotonicNanos(): Long = System.nanoTime()
}

fun interface ReportIdGenerator {
    fun newId(): UUID
}

enum class ReportCheckRole(val wire: String) {
    REPORTER("reporter"),
    REPORTED("reported");

    companion object {
        fun fromWire(value: String): ReportCheckRole? = entries.firstOrNull { it.wire == value }
    }
}

enum class ReportCheckStatus(val wire: String, val idRule: CheckIdRule) {
    NOT_REQUESTED("NOT_REQUESTED", CheckIdRule.FORBIDDEN),
    ACCEPTED("ACCEPTED", CheckIdRule.REQUIRED),
    BUSY("BUSY", CheckIdRule.FORBIDDEN),
    INVALID_PLAYER("INVALID_PLAYER", CheckIdRule.FORBIDDEN),
    PLAYER_NOT_FOUND("PLAYER_NOT_FOUND", CheckIdRule.FORBIDDEN),
    NOT_CONFIGURED("NOT_CONFIGURED", CheckIdRule.FORBIDDEN),
    BACKEND_ERROR("BACKEND_ERROR", CheckIdRule.OPTIONAL),
    INVALID_RESPONSE("INVALID_RESPONSE", CheckIdRule.OPTIONAL),
    SEND_FAILED("SEND_FAILED", CheckIdRule.REQUIRED),
    PLAYER_LEFT("PLAYER_LEFT", CheckIdRule.OPTIONAL),
    SHUTTING_DOWN("SHUTTING_DOWN", CheckIdRule.OPTIONAL),
    TIMEOUT("TIMEOUT", CheckIdRule.OPTIONAL),
    CONTROLLER_ERROR("CONTROLLER_ERROR", CheckIdRule.OPTIONAL),
    CONTROLLER_ABSENT("CONTROLLER_ABSENT", CheckIdRule.FORBIDDEN),
    PROTOCOL_ERROR("PROTOCOL_ERROR", CheckIdRule.OPTIONAL);

    enum class CheckIdRule { REQUIRED, FORBIDDEN, OPTIONAL }

    companion object {
        fun fromWire(value: String): ReportCheckStatus? = entries.firstOrNull { it.wire == value }
    }
}

data class ReportCheckState(
    val role: ReportCheckRole,
    val playerUuid: UUID,
    val checkId: UUID?,
    val deliveryStatus: ReportCheckStatus,
    val failureReason: String?,
    val updatedAt: Instant,
)

data class ReportCheckResult(
    val status: ReportCheckStatus,
    val checkId: UUID? = null,
    val failureReason: String? = null,
) {
    /** Enforces the API 0.5/backend ID rules and never retains an ID from an invalid result. */
    fun normalized(): ReportCheckResult {
        if (status == ReportCheckStatus.NOT_REQUESTED) return protocolError()
        val validId = when (status.idRule) {
            ReportCheckStatus.CheckIdRule.REQUIRED -> checkId != null
            ReportCheckStatus.CheckIdRule.FORBIDDEN -> checkId == null
            ReportCheckStatus.CheckIdRule.OPTIONAL -> true
        }
        if (!validId) return protocolError()
        return copy(failureReason = if (status == ReportCheckStatus.ACCEPTED) {
            null
        } else {
            sanitizeReportText(failureReason, 4_000)
        })
    }

    private fun protocolError() = ReportCheckResult(
        ReportCheckStatus.PROTOCOL_ERROR,
        failureReason = "Invalid LittleMice result contract",
    )
}

enum class ReportUpdateResult {
    SAVED,
    CONFLICT,
    REJECTED,
    UNDETERMINED,
}

fun interface ReportAcceptanceListener {
    /** Called after durable storage and limit commit. Implementations must schedule, not block. */
    fun onStored(report: ReportSubmission, receipt: ReportStoredReceipt)
}

interface ReportCheckRequester {
    suspend fun request(playerUuid: UUID): ReportCheckResult
}

interface ReportDeliveryUpdateClient {
    suspend fun updateDelivery(
        reportId: UUID,
        role: ReportCheckRole,
        playerUuid: UUID,
        result: ReportCheckResult,
    ): ReportUpdateResult
}

interface ReportRecordTickClient {
    suspend fun updateRecordTick(reportId: UUID, recordTick: Long): ReportUpdateResult
}

interface ReportArchiveStatusClient {
    suspend fun updateArchiveStatus(
        reportId: UUID,
        status: ReportArchiveStatus,
        error: String?,
    ): ReportUpdateResult
}

interface ReportArchiveStarter {
    suspend fun startExport(report: ReportSubmission): ReportRecordingStatus
    suspend fun abandonExport(report: ReportSubmission, status: ReportArchiveStatus): ReportRecordingStatus =
        ReportRecordingStatus.FAILED
}

data class ReportRecordingPosition(
    val recordingId: String,
    val tick: Long,
) {
    init {
        require(recordingId.isNotBlank())
        require(tick >= 0L)
    }
}

interface ReportRecordingPositionProvider {
    /** Returns the position at [submittedAt] in the recording for exactly [matchId], if available. */
    suspend fun capture(matchId: UUID, reportId: UUID, submittedAt: Instant): ReportRecordingPosition?

    /** Read-only recovery of an earlier capture; must never create a new current-tick position. */
    suspend fun lookup(matchId: UUID, reportId: UUID): ReportRecordingPosition? = null
}

object UnavailableReportRecordingPositionProvider : ReportRecordingPositionProvider {
    override suspend fun capture(matchId: UUID, reportId: UUID, submittedAt: Instant): ReportRecordingPosition? = null
}

enum class ReportReplayMarkerResult {
    CONFIRMED,
    SOURCE_CLOSED,
    UNAVAILABLE,
    REJECTED,
}

data class ReportReplayConfirmation(
    val result: ReportReplayMarkerResult,
    val position: ReportRecordingPosition?,
)

interface ReportReplayMarker {
    /** Called only after the report containing this recording position is confirmed stored. */
    suspend fun confirmAccepted(report: ReportSubmission): ReportReplayMarkerResult

    /** Returns the original position as well, including when the original POST had a null tick. */
    suspend fun confirmAcceptedWithPosition(report: ReportSubmission): ReportReplayConfirmation =
        ReportReplayConfirmation(confirmAccepted(report), null)
}

fun sanitizeReportText(value: String?, maxBytes: Int): String? {
    if (value == null || maxBytes <= 0) return null
    val cleaned = buildString(value.length) {
        for (char in value) append(if (Character.isISOControl(char)) ' ' else char)
    }.trim()
    if (cleaned.isEmpty()) return null
    val output = StringBuilder()
    var offset = 0
    var bytes = 0
    while (offset < cleaned.length) {
        val point = cleaned.codePointAt(offset)
        val text = String(Character.toChars(point))
        val size = text.toByteArray(Charsets.UTF_8).size
        if (bytes + size > maxBytes) break
        output.append(text)
        bytes += size
        offset += Character.charCount(point)
    }
    return output.toString().trimEnd().ifEmpty { null }
}
