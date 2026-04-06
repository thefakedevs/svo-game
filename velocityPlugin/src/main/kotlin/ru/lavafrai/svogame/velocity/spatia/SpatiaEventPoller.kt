package ru.lavafrai.svogame.velocity.spatia

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.slf4j.Logger
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import ru.lavafrai.svogame.shared.models.duel.DuelMatchResult
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.duel.DuelManager
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/**
 * Long-poll GET /events — см. [SpatiaEventTypes].
 *
 * - `session.prepared` — только лог (опционально); подготовка уже отражена в ответе POST /sessions.
 * - `session.finished` — [DuelManager.onMatchResult] при известной паре победитель/проигравший, иначе
 *   [DuelManager.clearDuelMatch]; затем перенос в лобби по [collectReturnPlayerUuids] и при необходимости
 *   по активному матчу ([DuelManager.findActiveMatch]) для `reason=error`/`timeout`/`cancelled`.
 */
class SpatiaEventPoller(
    private val configHolder: VelocityConfigHolder,
    private val client: SpatiaControlClient,
    private val duelManager: DuelManager,
    private val plugin: SvoVelocityPlugin,
    private val scope: CoroutineScope,
    private val logger: Logger,
) {
    private var cursor: Long = 0

    fun start() {
        val config = configHolder.config
        val s = config.duel.spatia
        if (!config.duel.enabled || !s.enabled || s.secret.isBlank()) return
        scope.launch {
            logger.info("Spatia event poller started (consumerId={})", s.pollingConsumerId)
            while (isActive) {
                try {
                    val beforeCursor = cursor
                    val poll = withContext(Dispatchers.IO) {
                        client.pollEvents(cursor)
                    }
                    for (ev in poll.events) {
                        when (ev.eventType) {
                            SpatiaEventTypes.SESSION_FINISHED -> handleFinished(ev)
                            SpatiaEventTypes.SESSION_PREPARED ->
                                logger.debug("Spatia {} (eventId={})", ev.eventType, ev.eventId)
                            else -> logger.debug("Spatia unknown event type: {}", ev.eventType)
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
                    // После рестарта Spatia соединение рвётся; старый afterEventId может указывать «в пустоту».
                    logger.warn("Spatia poll IO error: {} — resetting event cursor", e.message)
                    cursor = 0L
                    delay(5000)
                } catch (e: SpatiaControlException) {
                    val code = e.httpCode
                    val resetCursor = code != null && (code in 500..599 || code == 404)
                    if (resetCursor) {
                        logger.warn(
                            "Spatia poll HTTP {}: {} — resetting event cursor",
                            code,
                            e.message,
                        )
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

    private suspend fun handleFinished(ev: ControlEventEnvelope) {
        val payload = runCatching { client.parseSessionFinishedPayload(ev.payload) }.getOrElse { e ->
            logger.error("Bad session.finished payload", e)
            return
        }
        val ext = payload.externalSessionId ?: run {
            logger.warn("session.finished without externalSessionId")
            return
        }
        // sessionId — Spatia; externalSessionId — тот же UUID матча, что velocityMatchId при createSession.
        logger.info(
            "Spatia session.finished spatiaSessionId={} reason={} velocityMatchId(external)={}",
            payload.sessionId,
            payload.reason,
            ext,
        )
        if (payload.reason == SpatiaSessionFinishReasons.ERROR && payload.metadata != null) {
            logger.warn("Spatia session.finished error metadata: {}", payload.metadata)
        }
        val wl = resolveWinnerLoser(payload)
        var returnIds = collectReturnPlayerUuids(payload, wl?.first, wl?.second)
        val matchUuid = runCatching { UUID.fromString(ext) }.getOrNull()
        if (returnIds.isEmpty() && matchUuid != null) {
            duelManager.findActiveMatch(matchUuid)?.let { m ->
                returnIds = listOf(m.playerA, m.playerB)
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
        if (returnIds.isNotEmpty()) {
            plugin.sendPlayerUuidsToLobby(returnIds)
            logger.info("Spatia session.finished → sending {} player(s) to lobby", returnIds.size)
        } else {
            logger.warn("session.finished: no player UUIDs for lobby transfer (session={})", payload.sessionId)
        }
        if (wl != null) {
            val (winner, loser) = wl
            logger.info(
                "Spatia session.finished → onMatchResult matchId={} winner={} loser={}",
                ext,
                winner,
                loser,
            )
            duelManager.onMatchResult(
                DuelMatchResult(
                    matchId = ext,
                    winner = winner.toString(),
                    loser = loser.toString(),
                ),
            )
        } else {
            logger.info(
                "session.finished without winner/loser (reason={}) — clearing match {}",
                payload.reason,
                ext,
            )
            duelManager.clearDuelMatch(ext)
        }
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
        val msg = if (key == "messages.duel.spatia.finish.other") {
            Component.translatable(key, Component.text(reason))
        } else {
            Component.translatable(key)
        }
        for (uuid in playerUuids.distinct()) {
            plugin.server.getPlayer(uuid).orElse(null)?.sendMessage(msg.color(NamedTextColor.YELLOW))
        }
    }

    private fun collectReturnPlayerUuids(
        payload: SessionFinishedPayload,
        winner: UUID?,
        loser: UUID?,
    ): List<UUID> {
        val r = payload.result ?: ArenaGameReport()
        if (r.returnPlayers.isNotEmpty()) {
            val parsed = r.returnPlayers.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
            if (parsed.isNotEmpty()) return parsed.distinct()
        }
        val fromParticipants = r.participants.mapNotNull { runCatching { UUID.fromString(it.playerId) }.getOrNull() }
        if (fromParticipants.isNotEmpty()) return fromParticipants.distinct()
        if (winner != null && loser != null) return listOf(winner, loser)
        return emptyList()
    }

    private fun resolveWinnerLoser(payload: SessionFinishedPayload): Pair<UUID, UUID>? {
        val res = payload.result ?: return null
        val parts = res.participants
        if (parts.size >= 2) {
            val won = parts.filter { it.won }
            val lost = parts.filter { !it.won }
            if (won.size == 1 && lost.size == 1) {
                val w = runCatching { UUID.fromString(won[0].playerId) }.getOrNull() ?: return null
                val l = runCatching { UUID.fromString(lost[0].playerId) }.getOrNull() ?: return null
                return w to l
            }
        }
        val winnerEntry = res.winners.firstOrNull { it.kind.equals("player", ignoreCase = true) }
            ?: res.winners.firstOrNull()
            ?: return null
        val winnerId = runCatching { UUID.fromString(winnerEntry.id) }.getOrNull() ?: return null
        val fromParticipants = res.participants.mapNotNull { p ->
            runCatching { UUID.fromString(p.playerId) }.getOrNull()
        }
        if (fromParticipants.size >= 2) {
            val loserId = fromParticipants.firstOrNull { it != winnerId } ?: return null
            return winnerId to loserId
        }
        val fromReturn = res.returnPlayers.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
        if (fromReturn.size >= 2) {
            val loserId = fromReturn.firstOrNull { it != winnerId } ?: return null
            return winnerId to loserId
        }
        return null
    }
}
