package ru.lavafrai.svogame.shared.models.report

import kotlinx.serialization.Serializable
import java.util.concurrent.CompletableFuture

/** Versioned Redis boundary between Velocity and the game-server recording bridge. */
@Serializable
data class ReportRecordingRequest(
    val requestId: String,
    val reportId: String,
    val matchId: String,
    val submittedAt: String? = null,
    val recordingId: String? = null,
    val tick: Long? = null,
    val lookup: Boolean = false,
    val abandon: Boolean = false,
    val abandonStatus: ReportRecordingStatus? = null,
)

@Serializable
data class ReportRecordingResponse(
    val requestId: String,
    val reportId: String,
    val matchId: String,
    val status: ReportRecordingStatus,
    val recordingId: String? = null,
    val tick: Long? = null,
    val message: String? = null,
)

@Serializable
enum class ReportArchiveStatus {
    PROCESSING,
    READY,
    FAILED,
    UNAVAILABLE,
}

enum class ReportArchiveUploadResult {
    SAVED,
    CONFLICT,
    REJECTED,
    UNDETERMINED,
}

enum class ReportRecordingStatus {
    CAPTURED,
    MARKED,
    ALREADY_MARKED,
    SOURCE_CLOSED,
    UNAVAILABLE,
    REJECTED,
    PROCESSING,
    READY,
    FAILED,
    UNDETERMINED,
    PENDING,
}

/** Opaque game-side export state. Handles, paths and futures never cross Redis. */
data class ReportRecordingExport(
    val request: ReportRecordingRequest,
    var capture: ReportRecordingCapture,
    var output: CompletableFuture<*>,
    val result: CompletableFuture<ReportRecordingResponse>,
    val markerStatus: ReportRecordingStatus,
    var submitted: Boolean = false,
    @Volatile var state: ReportRecordingStatus = ReportRecordingStatus.PENDING,
)

data class ReportRecordingExportPreparation(
    val response: ReportRecordingResponse,
    val export: ReportRecordingExport?,
)
