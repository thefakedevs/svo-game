package ru.lavafrai.svogame.velocity.returning

import com.velocitypowered.api.proxy.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.slf4j.Logger
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class ReturnToLobbyService(
    private val plugin: SvoVelocityPlugin,
    private val scope: CoroutineScope,
    private val logger: Logger,
) {
    private val pendingLobbyReturnUntilMs = ConcurrentHashMap<UUID, Long>()
    private val returnRetryJobs = ConcurrentHashMap<UUID, Job>()
    private val trackedMatches = ConcurrentHashMap<UUID, TrackedMatch>()

    fun registerMatch(
        matchId: UUID,
        players: Collection<UUID>,
        timeoutMs: Long? = DEFAULT_MATCH_TIMEOUT_MS,
        onTimeout: (suspend (UUID, List<UUID>) -> Unit)? = null,
    ) {
        val participantIds = players.distinct()
        if (participantIds.isEmpty()) return

        trackedMatches.remove(matchId)?.timeoutJob?.cancel()
        val timeoutJob = timeoutMs?.let { timeout ->
            scope.launch {
                delay(timeout)
                val tracked = trackedMatches[matchId] ?: return@launch
                logger.warn(
                    "Tracked match {} timed out after {} ms; forcing lobby return for {} player(s)",
                    matchId,
                    timeout,
                    tracked.players.size,
                )
                onTimeout?.invoke(matchId, tracked.players)
                completeMatch(matchId, tracked.players, reason = "timeout")
            }
        }
        trackedMatches[matchId] = TrackedMatch(participantIds, timeoutJob)
    }

    fun completeMatch(
        matchId: UUID,
        fallbackPlayers: Collection<UUID> = emptyList(),
        reason: String = "finished",
    ): List<UUID> {
        val tracked = trackedMatches.remove(matchId)
        tracked?.timeoutJob?.cancel()
        val players = (tracked?.players.orEmpty() + fallbackPlayers).distinct()
        if (players.isNotEmpty()) {
            requestLobbyReturn(players, reason)
        } else {
            logger.warn("Match {} completed ({}) without known players to return", matchId, reason)
        }
        return players
    }

    fun discardMatch(matchId: UUID) {
        trackedMatches.remove(matchId)?.timeoutJob?.cancel()
    }

    fun getTrackedPlayers(matchId: UUID): List<UUID> = trackedMatches[matchId]?.players.orEmpty()

    fun requestLobbyReturn(players: Collection<UUID>, reason: String = "unspecified") {
        val until = System.currentTimeMillis() + PENDING_RETURN_TTL_MS
        players.distinct().forEach { uuid ->
            pendingLobbyReturnUntilMs[uuid] = until
            scheduleRetry(uuid, reason)
        }
    }

    fun hasPendingLobbyReturn(uuid: UUID): Boolean {
        val until = pendingLobbyReturnUntilMs[uuid] ?: return false
        if (System.currentTimeMillis() >= until) {
            pendingLobbyReturnUntilMs.remove(uuid)
            returnRetryJobs.remove(uuid)?.cancel()
            return false
        }
        return true
    }

    fun onPlayerConnected(player: Player) {
        val uuid = player.uniqueId
        if (!hasPendingLobbyReturn(uuid)) return
        if (isOnLobby(player)) {
            clearPendingLobbyReturn(uuid)
        } else {
            scheduleRetry(uuid, "player connected while pending return")
        }
    }

    fun clearPendingLobbyReturn(uuid: UUID) {
        pendingLobbyReturnUntilMs.remove(uuid)
        returnRetryJobs.remove(uuid)?.cancel()
    }

    private fun scheduleRetry(uuid: UUID, reason: String) {
        val existing = returnRetryJobs[uuid]
        if (existing?.isActive == true) return

        returnRetryJobs[uuid] = scope.launch {
            repeat(RETURN_ATTEMPTS) { attempt ->
                if (!hasPendingLobbyReturn(uuid)) return@launch

                val player = plugin.server.getPlayer(uuid).orElse(null)
                if (player == null) {
                    delay(RETRY_DELAY_MS)
                    return@repeat
                }

                if (isOnLobby(player)) {
                    clearPendingLobbyReturn(uuid)
                    return@launch
                }

                try {
                    logger.info(
                        "Attempting lobby return for {} (attempt {}/{}, reason={})",
                        uuid,
                        attempt + 1,
                        RETURN_ATTEMPTS,
                        reason,
                    )
                    withContext(Dispatchers.IO) {
                        player.createConnectionRequest(plugin.lobbyServer)
                            .connect()
                            .get(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    }
                } catch (e: Exception) {
                    logger.warn("Lobby return attempt failed for {}: {}", uuid, e.message)
                }

                delay(POST_CONNECT_SETTLE_MS)
                val refreshed = plugin.server.getPlayer(uuid).orElse(null)
                if (refreshed != null && isOnLobby(refreshed)) {
                    clearPendingLobbyReturn(uuid)
                    return@launch
                }

                delay(RETRY_DELAY_MS)
            }

            if (hasPendingLobbyReturn(uuid)) {
                logger.warn("Lobby return retries exhausted for {}; player remains pending for reconnect override", uuid)
            }
        }
    }

    private fun isOnLobby(player: Player): Boolean {
        val currentName = player.currentServer.orElse(null)?.serverInfo?.name
        return currentName == plugin.lobbyServer.serverInfo.name
    }

    private data class TrackedMatch(
        val players: List<UUID>,
        val timeoutJob: Job?,
    )

    private companion object {
        private const val DEFAULT_MATCH_TIMEOUT_MS = 20 * 60 * 1000L
        private const val PENDING_RETURN_TTL_MS = 5 * 60 * 1000L
        private const val RETURN_ATTEMPTS = 10
        private const val RETRY_DELAY_MS = 3_000L
        private const val POST_CONNECT_SETTLE_MS = 750L
        private const val CONNECT_TIMEOUT_MS = 10_000L
    }
}
