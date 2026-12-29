package ru.lavafrai.svogame.velocity.returning

import com.velocitypowered.api.proxy.Player
import kotlinx.coroutines.*
import org.slf4j.Logger
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import java.util.UUID
import java.util.concurrent.TimeUnit

/** A retry belongs to exactly one assignment. Re-joining even the same match invalidates it. */
class ReturnToLobbyService(
    private val plugin: SvoVelocityPlugin,
    private val scope: CoroutineScope,
    private val logger: Logger,
) {
    private class Ticket(val matchId: UUID, val until: Long, var job: Job? = null)
    private val pending = mutableMapOf<UUID, Ticket>()

    @Synchronized fun reserve(id: UUID) {
        pending.remove(id)?.job?.cancel()
    }

    @Synchronized fun request(match: UUID, players: Collection<UUID>) {
        val config = plugin.configHolder.config
        val limits = config.recovery
        players.distinct().forEach { id ->
            reserve(id)
            val ticket = Ticket(match, System.currentTimeMillis() + limits.pendingReturnSeconds * 1000L)
            pending[id] = ticket
            ticket.job = scope.launch {
                try {
                    repeat(limits.returnToLobbyAttempts) {
                        val player = plugin.server.getPlayer(id).orElse(null) ?: return@launch
                        if (isOnLobby(player)) return@launch
                        val connection = synchronized(this@ReturnToLobbyService) {
                            if (pending[id] !== ticket || System.currentTimeMillis() >= ticket.until) return@launch
                            player.createConnectionRequest(plugin.lobbyServer).connect()
                        }
                        try {
                            connection.get(config.timeouts.connectSeconds.toLong(), TimeUnit.SECONDS)
                        } catch (e: Exception) {
                            connection.cancel(false)
                            logger.warn("Lobby return {} for {} failed ({})", ticket.matchId, id, e.javaClass.simpleName)
                        }
                        delay(limits.postConnectSettleMs.toLong())
                        if (isOnLobby(player)) return@launch
                        delay(limits.returnToLobbyRetrySeconds * 1000L)
                    }
                    logger.warn("Lobby retries exhausted for {} in {}", id, match)
                } finally {
                    synchronized(this@ReturnToLobbyService) { pending.remove(id, ticket) }
                }
            }
        }
    }

    fun onPlayerConnected(player: Player) {
        if (isOnLobby(player)) reserve(player.uniqueId)
    }

    private fun isOnLobby(player: Player) =
        player.currentServer.orElse(null)?.serverInfo?.name == plugin.lobbyServer.serverInfo.name
}
