package ru.lavafrai.svogame.velocity.report

import com.velocitypowered.api.proxy.ProxyServer
import dev.baechka.littlemiceclient.LittleMiceClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.report.ReportArchiveStatus
import ru.lavafrai.svogame.shared.models.report.ReportRecordingStatus
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** API 0.5 adapter. The controller remains optional and is invoked only through the client wrapper. */
class LittleMiceReportCheckRequester(
    private val server: ProxyServer,
) : ReportCheckRequester {
    override suspend fun request(playerUuid: UUID): ReportCheckResult {
        val client = try {
            LittleMiceClient.connect(server)
        } catch (_: Exception) {
            return controllerError("Controller connection failed")
        } catch (_: LinkageError) {
            return controllerError("Controller API is unavailable")
        }
        if (client.isEmpty) return ReportCheckResult(ReportCheckStatus.CONTROLLER_ABSENT)

        val result = try {
            withTimeoutOrNull(CHECK_TIMEOUT_MILLIS) {
                client.get().requestCheck(playerUuid.toString()).await()
            }
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (_: Exception) {
            return controllerError("Controller request failed")
        } catch (_: LinkageError) {
            return controllerError("Controller API linkage failed")
        } ?: return ReportCheckResult(
            ReportCheckStatus.TIMEOUT,
            failureReason = "Controller request timed out",
        )

        val status = try {
            ReportCheckStatus.valueOf(result.status().name)
        } catch (_: Exception) {
            return protocolError()
        }
        if (status == ReportCheckStatus.NOT_REQUESTED || result.playerUuid() != playerUuid.toString()) {
            return protocolError()
        }
        val checkId = result.checkId().orElse(null)?.let { value ->
            try {
                val parsed = UUID.fromString(value)
                if (value != parsed.toString()) return protocolError()
                parsed
            } catch (_: Exception) {
                return protocolError()
            }
        }
        return ReportCheckResult(
            status = status,
            checkId = checkId,
            failureReason = if (result.isAccepted) null else sanitizeReportText(result.message(), 4_000),
        ).normalized()
    }

    private fun controllerError(message: String) = ReportCheckResult(
        ReportCheckStatus.CONTROLLER_ERROR,
        failureReason = message,
    )

    private fun protocolError() = ReportCheckResult(
        ReportCheckStatus.PROTOCOL_ERROR,
        failureReason = "Invalid LittleMice response",
    )

    private companion object {
        const val CHECK_TIMEOUT_MILLIS = 20_000L
    }
}

/**
 * Schedules independent follow-up work after durable report storage. Per-role single-flight keeps
 * competing HTTP receipts from creating duplicate checks and retries the same result after PUT errors.
 */
class ReportFollowUpService(
    private val scope: CoroutineScope,
    private val requester: ReportCheckRequester,
    private val updates: ReportDeliveryUpdateClient,
    private val logger: Logger,
    private val replayMarker: ReportReplayMarker? = null,
    private val recordTicks: ReportRecordTickClient? = null,
    private val archiveStatuses: ReportArchiveStatusClient? = null,
    private val archiveStarter: ReportArchiveStarter? = null,
) : ReportAcceptanceListener {
    private val roleLocks = ConcurrentHashMap<RoleKey, Mutex>()
    private val progress = ConcurrentHashMap<RoleKey, RoleProgress>()
    private val markerLocks = ConcurrentHashMap<UUID, Mutex>()
    private val markerResults = ConcurrentHashMap<UUID, ReportReplayConfirmation>()
    private val stoppedReports = ConcurrentHashMap.newKeySet<UUID>()

    override fun onStored(report: ReportSubmission, receipt: ReportStoredReceipt) {
        scope.launch { process(report, receipt) }
        if (replayMarker != null) scope.launch { processReplay(report, receipt) }
    }

    suspend fun process(report: ReportSubmission, receipt: ReportStoredReceipt) = supervisorScope {
        receipt.checks.map { check ->
            async {
                try {
                    processRole(report, check)
                } catch (e: CancellationException) {
                    throw e
                } catch (error: Exception) {
                    logger.warn(
                        "Report check processing failed for report {} role {} ({})",
                        report.reportId, check.role, error.javaClass.simpleName,
                    )
                }
            }
        }.awaitAll()
        Unit
    }

    private suspend fun processRole(report: ReportSubmission, check: ReportCheckState) {
        val key = RoleKey(report.reportId, check.role)
        val lock = roleLocks.computeIfAbsent(key) { Mutex() }
        lock.withLock {
            val existing = progress[key]
            if (check.deliveryStatus != ReportCheckStatus.NOT_REQUESTED) {
                // The backend is authoritative: a stored role is never requested or overwritten again.
                progress[key] = RoleProgress(
                    ReportCheckResult(check.deliveryStatus, check.checkId, check.failureReason).normalized(),
                    finished = true,
                )
                return@withLock
            }
            if (existing?.finished == true) return@withLock
            if (existing != null) {
                saveResult(report, check.playerUuid, key, existing.result)
                return@withLock
            }

            val result = try {
                requester.request(check.playerUuid).normalized()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ReportCheckResult(
                    ReportCheckStatus.CONTROLLER_ERROR,
                    failureReason = "Controller request failed",
                )
            } catch (_: LinkageError) {
                ReportCheckResult(
                    ReportCheckStatus.CONTROLLER_ERROR,
                    failureReason = "Controller API linkage failed",
                )
            }
            // Cache before PUT: a retry must never create another LittleMice check.
            progress[key] = RoleProgress(result, finished = false)
            saveResult(report, check.playerUuid, key, result)
        }
    }

    private suspend fun saveResult(
        report: ReportSubmission,
        playerUuid: UUID,
        key: RoleKey,
        result: ReportCheckResult,
    ) {
        val update = updates.updateDelivery(report.reportId, key.role, playerUuid, result)
        when (update) {
            ReportUpdateResult.SAVED -> progress[key] = RoleProgress(result, finished = true)
            ReportUpdateResult.CONFLICT -> {
                // Another result won the race. Never overwrite it with our local value.
                progress[key] = RoleProgress(result, finished = true)
                logger.warn("Report check conflict for report {} role {}", report.reportId, key.role)
            }
            ReportUpdateResult.REJECTED -> {
                progress[key] = RoleProgress(result, finished = true)
                logger.warn("Report check update rejected for report {} role {}", report.reportId, key.role)
            }
            ReportUpdateResult.UNDETERMINED -> {
                // Keep the exact result unfinished so a later receipt retries PUT, not requestCheck.
                logger.warn("Report check update is undetermined for report {} role {}", report.reportId, key.role)
            }
        }
    }

    suspend fun processReplay(report: ReportSubmission, receipt: ReportStoredReceipt) {
        if (report.reportId in stoppedReports) return
        val confirmation = confirmWithPosition(report)
        when (confirmation.result) {
            ReportReplayMarkerResult.UNAVAILABLE -> {
                abandon(report, confirmation.position, ReportArchiveStatus.UNAVAILABLE)
                updateArchiveStatus(report.reportId, ReportArchiveStatus.UNAVAILABLE, "Recording is unavailable")
                return
            }
            ReportReplayMarkerResult.REJECTED -> {
                abandon(report, confirmation.position, ReportArchiveStatus.FAILED)
                stoppedReports += report.reportId
                updateArchiveStatus(report.reportId, ReportArchiveStatus.FAILED, "Recording confirmation was rejected")
                return
            }
            ReportReplayMarkerResult.CONFIRMED ->
                logger.info("Replay marker confirmed for report {}", report.reportId)
            ReportReplayMarkerResult.SOURCE_CLOSED ->
                logger.info("Full-ZIP marker was not added for report {}; original fragment may continue", report.reportId)
        }
        val position = confirmation.position
        if (position == null) {
            abandon(report, null, ReportArchiveStatus.UNAVAILABLE)
            updateArchiveStatus(report.reportId, ReportArchiveStatus.UNAVAILABLE, "Recording position is unavailable")
            return
        }

        if (receipt.recordTick == null && report.recordingTick == null) {
            val update = try {
                recordTicks?.updateRecordTick(report.reportId, position.tick) ?: ReportUpdateResult.REJECTED
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ReportUpdateResult.UNDETERMINED
            }
            when (update) {
                ReportUpdateResult.SAVED -> Unit
                ReportUpdateResult.CONFLICT -> {
                    abandon(report, position, ReportArchiveStatus.FAILED)
                    stoppedReports += report.reportId
                    logger.warn("Record-tick conflict for report {}; export is stopped", report.reportId)
                    return
                }
                ReportUpdateResult.REJECTED -> {
                    abandon(report, position, ReportArchiveStatus.FAILED)
                    stoppedReports += report.reportId
                    updateArchiveStatus(report.reportId, ReportArchiveStatus.FAILED, "Record-tick update was rejected")
                    return
                }
                ReportUpdateResult.UNDETERMINED -> {
                    logger.warn("Record-tick update is undetermined for report {}; export is waiting", report.reportId)
                    return
                }
            }
        }
        val expectedTick = receipt.recordTick ?: report.recordingTick
        if (expectedTick != null && expectedTick != position.tick) {
            abandon(report, position, ReportArchiveStatus.FAILED)
            stoppedReports += report.reportId
            logger.warn("Record-tick mismatch for report {}; export is stopped", report.reportId)
            return
        }

        val linked = report.copy(recordingId = position.recordingId, recordingTick = position.tick)
        val status = try {
            archiveStarter?.startExport(linked) ?: ReportRecordingStatus.UNAVAILABLE
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ReportRecordingStatus.UNAVAILABLE
        }
        when (status) {
            ReportRecordingStatus.PENDING -> logger.info("Archive export accepted for report {}", report.reportId)
            ReportRecordingStatus.PROCESSING -> logger.info("Archive export started for report {}", report.reportId)
            ReportRecordingStatus.READY -> logger.info("Archive is already ready for report {}", report.reportId)
            ReportRecordingStatus.UNAVAILABLE ->
                updateArchiveStatus(report.reportId, ReportArchiveStatus.UNAVAILABLE, "Archive export is unavailable")
            ReportRecordingStatus.REJECTED -> {
                abandon(report, position, ReportArchiveStatus.FAILED)
                stoppedReports += report.reportId
                updateArchiveStatus(report.reportId, ReportArchiveStatus.FAILED, "Archive export was rejected")
            }
            ReportRecordingStatus.FAILED ->
                logger.warn("Archive export failed for report {}", report.reportId)
            else -> logger.warn("Unexpected archive export status {} for report {}", status, report.reportId)
        }
    }

    suspend fun confirmMarker(report: ReportSubmission): ReportReplayMarkerResult? =
        if (replayMarker == null || report.recordingId == null || report.recordingTick == null) {
            null
        } else {
            confirmWithPosition(report).result
        }

    private suspend fun confirmWithPosition(report: ReportSubmission): ReportReplayConfirmation {
        val marker = replayMarker ?: return ReportReplayConfirmation(ReportReplayMarkerResult.UNAVAILABLE, null)
        val lock = markerLocks.computeIfAbsent(report.reportId) { Mutex() }
        return lock.withLock {
            markerResults[report.reportId]?.let { return@withLock it }
            val confirmation = try {
                marker.confirmAcceptedWithPosition(report)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ReportReplayConfirmation(ReportReplayMarkerResult.UNAVAILABLE, null)
            } catch (_: LinkageError) {
                ReportReplayConfirmation(ReportReplayMarkerResult.UNAVAILABLE, null)
            }
            if (confirmation.result != ReportReplayMarkerResult.UNAVAILABLE) {
                markerResults[report.reportId] = confirmation
            }
            confirmation
        }
    }

    private suspend fun abandon(
        report: ReportSubmission,
        position: ReportRecordingPosition?,
        status: ReportArchiveStatus,
    ) {
        val linked = report.copy(
            recordingId = position?.recordingId ?: report.recordingId,
            recordingTick = position?.tick ?: report.recordingTick,
        )
        try {
            archiveStarter?.abandonExport(linked, status)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            logger.warn("Archive abandonment failed for report {}", report.reportId)
        }
    }

    private suspend fun updateArchiveStatus(reportId: UUID, status: ReportArchiveStatus, error: String) {
        try {
            archiveStatuses?.updateArchiveStatus(reportId, status, error)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            logger.warn("Archive status update failed for report {} ({})", reportId, status)
        }
    }

    private data class RoleKey(val reportId: UUID, val role: ReportCheckRole)
    private data class RoleProgress(val result: ReportCheckResult, val finished: Boolean)
}
