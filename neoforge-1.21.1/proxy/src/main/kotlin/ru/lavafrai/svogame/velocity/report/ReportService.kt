package ru.lavafrai.svogame.velocity.report

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.MatchRoster
import ru.lavafrai.svogame.shared.models.match.ServerPhase
import ru.lavafrai.svogame.shared.models.match.ctfRoster
import ru.lavafrai.svogame.velocity.match.MatchView
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Validates and stores reports. A per-sender stripe covers validation, delivery and limit commit,
 * so concurrent commands cannot both pass the same sender's limits. Failed delivery commits nothing.
 */
class ReportService(
    private val matchView: () -> MatchView,
    private val players: ReportPlayerDirectory,
    private val roles: ReportRoleChecker,
    private val delivery: ReportDelivery,
    private val clock: ReportClock = SystemReportClock,
    private val reportIds: ReportIdGenerator = ReportIdGenerator { UUID.randomUUID() },
    private val recordingPosition: ReportRecordingPositionProvider = UnavailableReportRecordingPositionProvider,
    private val acceptanceListeners: List<ReportAcceptanceListener> = emptyList(),
    private val listenerErrorHandler: (Throwable) -> Unit = {},
) {
    private val locks = Array(LOCK_STRIPES) { Mutex() }
    private val states = ConcurrentHashMap<UUID, SenderLimits>()

    suspend fun submit(sender: ReportPlayer, targetName: String, reason: String): ReportOutcome {
        val cleanedReason = reason.trim()
        if (cleanedReason.isEmpty()) return rejected(ReportRejectionStatus.INVALID_REASON)
        // This is the command arrival time, not a later storage-completion time.
        val submittedAt = clock.utcNow().truncatedTo(ChronoUnit.MICROS)
        return locks[Math.floorMod(sender.uuid.hashCode(), locks.size)].withLock {
            submitLocked(sender, targetName, cleanedReason, submittedAt)
        }
    }

    private suspend fun submitLocked(
        sender: ReportPlayer,
        targetName: String,
        reason: String,
        submittedAt: Instant,
    ): ReportOutcome {
        val limits = states.computeIfAbsent(sender.uuid) { SenderLimits() }
        val now = clock.monotonicNanos()
        val lastAccepted = limits.lastAcceptedNanos
        if (lastAccepted != null) {
            val retryAfter = cooldownRemaining(lastAccepted, now)
            if (retryAfter != null) {
                return rejected(ReportRejectionStatus.COOLDOWN, retryAfterSeconds = retryAfter)
            }
        }

        if (players.findByUuid(sender.uuid) == null) return rejected(ReportRejectionStatus.PLAYER_LEFT)
        val target = players.findByUsername(targetName) ?: return rejected(ReportRejectionStatus.TARGET_NOT_FOUND)
        if (target.uuid == sender.uuid) return rejected(ReportRejectionStatus.SELF_REPORT)

        val initial = when (val evaluation = evaluate(matchView(), sender.uuid, target.uuid)) {
            is ContextEvaluation.Invalid -> return rejected(evaluation.status)
            is ContextEvaluation.Valid -> evaluation.context
        }
        if (limits.targetsByMatch[initial.matchId]?.contains(target.uuid) == true) {
            return rejected(ReportRejectionStatus.DUPLICATE_TARGET)
        }

        // Capture the recording position before role/network delays. The provider must resolve the
        // position at submittedAt in this exact match, never derive a tick from the current time.
        val reportId = reportIds.newId()
        val position = try {
            recordingPosition.capture(initial.matchId, reportId, submittedAt)
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }

        val admin = try {
            roles.hasGroup(target.uuid, ADMIN_GROUP)
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            return rejected(ReportRejectionStatus.ROLE_UNCONFIRMED)
        } catch (_: Exception) {
            return rejected(ReportRejectionStatus.ROLE_UNCONFIRMED)
        } catch (_: LinkageError) {
            return rejected(ReportRejectionStatus.ROLE_UNCONFIRMED)
        }
        if (admin) return rejected(ReportRejectionStatus.TARGET_ADMIN)

        // Role loading suspends. Do not deliver against a roster/match that changed meanwhile.
        val currentSender = players.findByUuid(sender.uuid)
        val currentTarget = players.findByUsername(targetName)
        if (currentSender == null || currentTarget?.uuid != target.uuid) {
            return rejected(ReportRejectionStatus.PLAYER_LEFT)
        }
        when (val latest = evaluate(matchView(), sender.uuid, target.uuid)) {
            is ContextEvaluation.Invalid -> return rejected(ReportRejectionStatus.MATCH_CHANGED)
            is ContextEvaluation.Valid -> if (latest.context != initial) {
                return rejected(ReportRejectionStatus.MATCH_CHANGED)
            }
        }

        val report = ReportSubmission(
            reportId = reportId,
            matchId = initial.matchId,
            reporter = ReportParticipant(
                uuid = sender.uuid,
                username = sender.username,
                teamId = initial.reporterTeam.id,
                teamName = initial.reporterTeam.displayName,
            ),
            target = ReportParticipant(
                uuid = target.uuid,
                username = target.username,
                teamId = initial.targetTeam.id,
                teamName = initial.targetTeam.displayName,
            ),
            mapId = initial.mapId,
            modeId = initial.modeId,
            reason = reason,
            submittedAt = submittedAt,
            recordingTick = position?.tick,
            recordingId = position?.recordingId,
        )

        val stored = try {
            delivery.deliver(report)
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            ReportDeliveryResult.Failed(ReportDeliveryError.FAILED)
        } catch (_: Exception) {
            ReportDeliveryResult.Failed(ReportDeliveryError.FAILED)
        } catch (_: LinkageError) {
            ReportDeliveryResult.Failed(ReportDeliveryError.FAILED)
        }
        when (stored) {
            is ReportDeliveryResult.Stored -> {
                // Only durable acceptance consumes either limit. The stripe makes this commit atomic.
                limits.lastAcceptedNanos = clock.monotonicNanos()
                limits.targetsByMatch.getOrPut(initial.matchId) { mutableSetOf() }.add(target.uuid)
                if (stored.receipt != null) notifyStored(report, stored.receipt)
                return ReportOutcome.Accepted(report, stored.receipt)
            }
            is ReportDeliveryResult.Failed -> return rejected(
                if (stored.error == ReportDeliveryError.UNDETERMINED) {
                    ReportRejectionStatus.DELIVERY_UNDETERMINED
                } else {
                    ReportRejectionStatus.DELIVERY_NOT_SAVED
                },
                report = report,
                deliveryError = stored.error,
            )
        }
    }

    private fun notifyStored(report: ReportSubmission, receipt: ReportStoredReceipt) {
        for (listener in acceptanceListeners) {
            try {
                listener.onStored(report, receipt)
            } catch (error: Exception) {
                runCatching { listenerErrorHandler(error) }
            } catch (error: LinkageError) {
                runCatching { listenerErrorHandler(error) }
            }
        }
    }

    private fun evaluate(view: MatchView, reporter: UUID, target: UUID): ContextEvaluation {
        if (view.phase != ServerPhase.IN_GAME) return ContextEvaluation.Invalid(ReportRejectionStatus.NO_ACTIVE_MATCH)
        val game = view.game ?: return ContextEvaluation.Invalid(ReportRejectionStatus.NO_ACTIVE_MATCH)
        if (view.matchId != game.gameId || game.result != null) {
            return ContextEvaluation.Invalid(ReportRejectionStatus.NO_ACTIVE_MATCH)
        }
        if (!game.hasPlayer(reporter)) {
            return ContextEvaluation.Invalid(ReportRejectionStatus.REPORTER_NOT_IN_MATCH)
        }
        if (!game.hasPlayer(target)) {
            return ContextEvaluation.Invalid(ReportRejectionStatus.TARGET_NOT_IN_MATCH)
        }
        if (game.isSpectator(reporter) || game.isSpectator(target)) {
            return ContextEvaluation.Invalid(ReportRejectionStatus.SPECTATOR)
        }

        val roster = game.matchBootSpec?.roster ?: game.ctfRoster()
        if (roster.isSpectator(reporter) || roster.isSpectator(target)) {
            return ContextEvaluation.Invalid(ReportRejectionStatus.SPECTATOR)
        }
        val reporterSide = roster.sides.singleOrNull { it.hasPlayer(reporter) }
            ?: return ContextEvaluation.Invalid(ReportRejectionStatus.TEAM_UNCONFIRMED)
        val targetSide = roster.sides.singleOrNull { it.hasPlayer(target) }
            ?: return ContextEvaluation.Invalid(ReportRejectionStatus.TEAM_UNCONFIRMED)
        return ContextEvaluation.Valid(
            ReportContext(
                matchId = game.gameId,
                mapId = game.mapInfo.mapId,
                modeId = game.modeId.value,
                reporterTeam = ReportTeam(reporterSide.id, reporterSide.displayName),
                targetTeam = ReportTeam(targetSide.id, targetSide.displayName),
            )
        )
    }

    private fun OngoingGame.hasPlayer(uuid: UUID) = players.any { it.uuid == uuid }
    private fun OngoingGame.isSpectator(uuid: UUID) = spectatorTeam.any { it.uuid == uuid }
    private fun MatchRoster.isSpectator(uuid: UUID) = spectators.any { it.uuid == uuid }
    private fun ru.lavafrai.svogame.shared.models.match.MatchSide.hasPlayer(uuid: UUID) =
        players.any { it.uuid == uuid }

    private fun cooldownRemaining(lastAccepted: Long, now: Long): Long? {
        val elapsed = now - lastAccepted
        if (elapsed >= COOLDOWN_NANOS) return null
        val remaining = COOLDOWN_NANOS - elapsed
        return (remaining + NANOS_PER_SECOND - 1L) / NANOS_PER_SECOND
    }

    private fun rejected(
        status: ReportRejectionStatus,
        report: ReportSubmission? = null,
        retryAfterSeconds: Long? = null,
        deliveryError: ReportDeliveryError? = null,
    ) = ReportOutcome.Rejected(status, report, retryAfterSeconds, deliveryError)

    private class SenderLimits {
        var lastAcceptedNanos: Long? = null
        val targetsByMatch = mutableMapOf<UUID, MutableSet<UUID>>()
    }

    private data class ReportTeam(val id: String, val displayName: String)

    private data class ReportContext(
        val matchId: UUID,
        val mapId: String,
        val modeId: String,
        val reporterTeam: ReportTeam,
        val targetTeam: ReportTeam,
    )

    private sealed interface ContextEvaluation {
        data class Valid(val context: ReportContext) : ContextEvaluation
        data class Invalid(val status: ReportRejectionStatus) : ContextEvaluation
    }

    private companion object {
        const val ADMIN_GROUP = "admin"
        const val LOCK_STRIPES = 64
        const val NANOS_PER_SECOND = 1_000_000_000L
        const val COOLDOWN_NANOS = 180L * NANOS_PER_SECOND
    }
}
