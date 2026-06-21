package ru.lavafrai.svogame.velocity.spatia

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.duel.DuelMatchResult
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.duel.DuelManager
import ru.lavafrai.svogame.velocity.returning.ReturnToLobbyService
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

class SpatiaEventPoller(
    private val configHolder: VelocityConfigHolder,
    private val client: SpatiaControlClient,
    private val duelManager: DuelManager,
    private val plugin: SvoVelocityPlugin,
    private val returnToLobbyService: ReturnToLobbyService,
    private val scope: CoroutineScope,
    private val logger: Logger,
) {
    private var cursor: Long = 0
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return

        val config = configHolder.config
        val spatia = config.duel.spatia
        if (!config.duel.enabled || !spatia.enabled || spatia.secret.isBlank()) return

        job = scope.launch {
            logger.info("Spatia event poller started (consumerId={})", spatia.pollingConsumerId)
            while (isActive) {
                try {
                    val beforeCursor = cursor
                    val poll = withContext(Dispatchers.IO) { client.pollEvents(cursor) }
                    for (event in poll.events) {
                        when (event.eventType) {
                            SpatiaEventTypes.SESSION_FINISHED -> handleFinished(event)
                            SpatiaEventTypes.SESSION_PREPARED ->
                                logger.debug("Spatia {} (eventId={})", event.eventType, event.eventId)
                            else -> logger.debug("Spatia unknown event type: {}", event.eventType)
                        }
                    }
                    cursor = poll.nextAfterEventId
                    if (poll.nextAfterEventId < beforeCursor) {
                        logger.info(
                            "Spatia event cursor moved backward ({} -> {}); control API likely restarted",
                            beforeCursor,
                            poll.nextAfterEventId,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    logger.warn("Spatia poll IO error: {} - resetting event cursor", e.message)
                    cursor = 0L
                    delay(5000)
                } catch (e: SpatiaControlException) {
                    val code = e.httpCode
                    val resetCursor = code != null && (code in 500..599 || code == 404)
                    if (resetCursor) {
                        logger.warn("Spatia poll HTTP {}: {} - resetting event cursor", code, e.message)
                        cursor = 0L
                    } else {
                        logger.warn("Spatia poll: {}", e.message)
                    }
                    delay(5000)
                } catch (e: Exception) {
                    logger.warn("Spatia poll: {}", e.message)
                    delay(5000)
                }
            }
        }
    }

    private suspend fun handleFinished(event: ControlEventEnvelope) {
        val payload = runCatching { client.parseSessionFinishedPayload(event.payload) }.getOrElse { e ->
            logger.error("Bad session.finished payload", e)
            return
        }
        val externalSessionId = payload.externalSessionId ?: run {
            logger.warn("session.finished without externalSessionId")
            return
        }

        logger.info(
            "Spatia session.finished spatiaSessionId={} reason={} velocityMatchId(external)={}",
            payload.sessionId,
            payload.reason,
            externalSessionId,
        )
        if (payload.reason == SpatiaSessionFinishReasons.ERROR && payload.metadata != null) {
            logger.warn("Spatia session.finished error metadata: {}", payload.metadata)
        }

        val winnerLoser = resolveWinnerLoser(payload)
        var returnIds = collectReturnPlayerUuids(payload, winnerLoser?.first, winnerLoser?.second)
        val matchUuid = runCatching { UUID.fromString(externalSessionId) }.getOrNull()

        if (returnIds.isEmpty() && matchUuid != null) {
            returnIds = returnToLobbyService.getTrackedPlayers(matchUuid)
        }
        if (returnIds.isEmpty() && matchUuid != null) {
            duelManager.findActiveMatch(matchUuid)?.let { match ->
                returnIds = listOf(match.playerA, match.playerB)
                logger.info(
                    "Spatia session.finished: using active match players for lobby (session={}, reason={})",
                    payload.sessionId,
                    payload.reason,
                )
            }
        }

        if (isNonVictoryFinishReason(payload.reason) && returnIds.isNotEmpty()) {
            notifyPlayersArenaAborted(returnIds, payload.reason)
        }

        if (winnerLoser != null) {
            val (winner, loser) = winnerLoser
            logger.info(
                "Spatia session.finished -> onMatchResult matchId={} winner={} loser={}",
                externalSessionId,
                winner,
                loser,
            )
            duelManager.onMatchResult(
                DuelMatchResult(
                    matchId = externalSessionId,
                    winner = winner.toString(),
                    loser = loser.toString(),
                ),
            )
            return
        }

        if (matchUuid != null) {
            val returned = returnToLobbyService.completeMatch(
                matchId = matchUuid,
                fallbackPlayers = returnIds,
                reason = "spatia ${payload.reason.lowercase()}",
            )
            if (returned.isNotEmpty()) {
                logger.info("Spatia session.finished -> sending {} player(s) to lobby", returned.size)
            } else {
                logger.warn("session.finished: no player UUIDs for lobby transfer (session={})", payload.sessionId)
            }
        } else if (returnIds.isNotEmpty()) {
            plugin.sendPlayerUuidsToLobby(returnIds)
            logger.info("Spatia session.finished -> sending {} player(s) to lobby", returnIds.size)
        } else {
            logger.warn("session.finished: no player UUIDs for lobby transfer (session={})", payload.sessionId)
        }

        logger.info(
            "session.finished without winner/loser (reason={}) - clearing match {}",
            payload.reason,
            externalSessionId,
        )
        duelManager.clearDuelMatch(externalSessionId)
    }

    private fun isNonVictoryFinishReason(reason: String): Boolean =
        reason == SpatiaSessionFinishReasons.ERROR ||
            reason == SpatiaSessionFinishReasons.TIMEOUT ||
            reason == SpatiaSessionFinishReasons.CANCELLED

    private fun notifyPlayersArenaAborted(playerUuids: List<UUID>, reason: String) {
        val key = when (reason) {
            SpatiaSessionFinishReasons.ERROR -> "messages.duel.spatia.finish.error"
            SpatiaSessionFinishReasons.TIMEOUT -> "messages.duel.spatia.finish.timeout"
            SpatiaSessionFinishReasons.CANCELLED -> "messages.duel.spatia.finish.cancelled"
            else -> "messages.duel.spatia.finish.other"
        }
        val message = if (key == "messages.duel.spatia.finish.other") {
            Component.translatable(key, Component.text(reason))
        } else {
            Component.translatable(key)
        }
        for (uuid in playerUuids.distinct()) {
            plugin.server.getPlayer(uuid).orElse(null)?.sendMessage(message.color(NamedTextColor.YELLOW))
        }
    }

    private fun collectReturnPlayerUuids(
        payload: SessionFinishedPayload,
        winner: UUID?,
        loser: UUID?,
    ): List<UUID> {
        val report = payload.result ?: ArenaGameReport()
        if (report.returnPlayers.isNotEmpty()) {
            val parsed = report.returnPlayers.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
            if (parsed.isNotEmpty()) return parsed.distinct()
        }
        val fromParticipants = report.participants.mapNotNull { runCatching { UUID.fromString(it.playerId) }.getOrNull() }
        if (fromParticipants.isNotEmpty()) return fromParticipants.distinct()
        if (winner != null && loser != null) return listOf(winner, loser)
        return emptyList()
    }

    private fun resolveWinnerLoser(payload: SessionFinishedPayload): Pair<UUID, UUID>? {
        val result = payload.result ?: return null
        val participants = result.participants
        if (participants.size >= 2) {
            val won = participants.filter { it.won }
            val lost = participants.filter { !it.won }
            if (won.size == 1 && lost.size == 1) {
                val winner = runCatching { UUID.fromString(won[0].playerId) }.getOrNull() ?: return null
                val loser = runCatching { UUID.fromString(lost[0].playerId) }.getOrNull() ?: return null
                return winner to loser
            }
        }

        val winnerEntry = result.winners.firstOrNull { it.kind.equals("player", ignoreCase = true) }
            ?: result.winners.firstOrNull()
            ?: return null
        val winnerId = runCatching { UUID.fromString(winnerEntry.id) }.getOrNull() ?: return null

        val fromParticipants = result.participants.mapNotNull { participant ->
            runCatching { UUID.fromString(participant.playerId) }.getOrNull()
        }
        if (fromParticipants.size >= 2) {
            val loserId = fromParticipants.firstOrNull { it != winnerId } ?: return null
            return winnerId to loserId
        }

        val fromReturnPlayers = result.returnPlayers.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
        if (fromReturnPlayers.size >= 2) {
            val loserId = fromReturnPlayers.firstOrNull { it != winnerId } ?: return null
            return winnerId to loserId
        }

        return null
    }
}
