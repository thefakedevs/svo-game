package ru.lavafrai.svogame.velocity.backend

import com.velocitypowered.api.proxy.ProxyServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.slf4j.Logger
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds

class SquadMembershipCache(
    private val server: ProxyServer,
    private val squadBackendClient: SquadBackendClient,
    private val scope: CoroutineScope,
    private val logger: Logger,
) {
    private val squadByUser = ConcurrentHashMap<UUID, String>()
    private val refreshInProgress = AtomicBoolean(false)
    private var refreshJob: Job? = null

    fun start() {
        if (refreshJob?.isActive == true) return

        refreshJob = scope.launch {
            refreshOnlinePlayers()
            while (true) {
                delay(REFRESH_INTERVAL_SECONDS.seconds)
                refreshOnlinePlayers()
            }
        }
    }

    fun refreshSoon() {
        scope.launch {
            delay(REFRESH_DEBOUNCE_SECONDS.seconds)
            refreshOnlinePlayers()
        }
    }

    fun remove(uuid: UUID) {
        squadByUser.remove(uuid)
    }

    fun areInSameSquad(first: UUID, second: UUID): Boolean {
        val firstSquad = squadByUser[first] ?: return false
        val secondSquad = squadByUser[second] ?: return false
        return firstSquad == secondSquad
    }

    fun getSquadId(uuid: UUID): String? = squadByUser[uuid]

    private fun refreshOnlinePlayers() {
        if (!refreshInProgress.compareAndSet(false, true)) return

        try {
            val onlinePlayers = server.allPlayers.toList()
            val onlineUuids = onlinePlayers.map { it.uniqueId }.toSet()
            if (onlineUuids.isEmpty()) {
                squadByUser.clear()
                return
            }

            val responses = squadBackendClient.getSquadsByUsers(onlineUuids.toList())
            val refreshed = HashMap<UUID, String>()
            for (response in responses) {
                for (user in response.matchedUsers) {
                    val uuid = runCatching { UUID.fromString(user.id) }.getOrNull() ?: continue
                    if (uuid in onlineUuids) refreshed[uuid] = response.squad.id
                }
            }

            squadByUser.keys.removeIf { it !in onlineUuids || it !in refreshed }
            refreshed.forEach { (uuid, squadId) -> squadByUser[uuid] = squadId }
        } catch (e: SquadBackendException) {
            logger.warn("Failed to refresh squad membership cache: {}", e.message)
        } catch (e: Exception) {
            logger.warn("Unexpected error while refreshing squad membership cache", e)
        } finally {
            refreshInProgress.set(false)
        }
    }

    private companion object {
        private const val REFRESH_INTERVAL_SECONDS = 30
        private const val REFRESH_DEBOUNCE_SECONDS = 2
    }
}
