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
    private val holder: ru.lavafrai.svogame.velocity.util.VelocityConfigHolder,
) {
    @Volatile var rows: List<SquadByUsersResponse> = emptyList()
        private set
    @Volatile var lastError: String? = null
        private set
    private val squadByUser = ConcurrentHashMap<UUID, String>()
    @Volatile private var observed = emptySet<UUID>()
    private val refreshInProgress = AtomicBoolean(false)
    private var refreshJob: Job? = null
    private var pendingRefresh: Job? = null

    fun start() {
        if (refreshJob?.isActive == true) return

        refreshJob = scope.launch {
            refreshOnlinePlayers()
            while (true) {
                delay(holder.config.tuning.squadRefreshSeconds.seconds)
                refreshOnlinePlayers()
            }
        }
    }

    @Synchronized fun refreshSoon() {
        if (pendingRefresh?.isActive == true) return
        pendingRefresh = scope.launch {
            delay(holder.config.tuning.squadDebounceSeconds.seconds)
            refreshOnlinePlayers()
        }
    }

    fun remove(uuid: UUID) {
        squadByUser.remove(uuid)
        observed = observed - uuid
    }

    fun areInSameSquad(first: UUID, second: UUID): Boolean {
        val firstSquad = squadByUser[first] ?: return false
        val secondSquad = squadByUser[second] ?: return false
        return firstSquad == secondSquad
    }

    fun getSquadId(uuid: UUID): String? = squadByUser[uuid]

    /** The first JOIN can beat the debounced refresh. Only command workers call this method. */
    fun forAssignment(uuid: UUID): String? {
        if (uuid in observed) return getSquadId(uuid)
        return try {
            squadBackendClient.getSquadsByUsers(listOf(uuid)).filter { squad ->
                squad.matchedUsers.any { it.id.equals(uuid.toString(), true) }
            }.singleOrNull()?.squad?.id
        } catch (e: Exception) {
            lastError = e.javaClass.simpleName
            logger.warn("Squad lookup failed for {} ({})", uuid, lastError)
            null
        }
    }

    private fun refreshOnlinePlayers() {
        if (!refreshInProgress.compareAndSet(false, true)) return

        try {
            val onlinePlayers = server.allPlayers.toList()
            val onlineUuids = onlinePlayers.map { it.uniqueId }.toSet()
            if (onlineUuids.isEmpty()) {
                observed = emptySet()
                rows = emptyList()
                squadByUser.clear()
                return
            }

            val responses = squadBackendClient.getSquadsByUsers(onlineUuids.toList())
            val refreshed = ru.lavafrai.svogame.velocity.matchmaking.Matchmaker.membership(
                onlineUuids.map { ru.lavafrai.svogame.shared.models.PlayerId(it) }, responses,
            ).mapKeys { it.key.uuid }
            rows = responses
            lastError = null
            squadByUser.keys.removeIf { it !in onlineUuids || it !in refreshed }
            refreshed.forEach { (uuid, squadId) -> squadByUser[uuid] = squadId }
            observed = onlineUuids
        } catch (e: SquadBackendException) {
            lastError = e.javaClass.simpleName
            logger.warn("Failed to refresh squad membership cache: {}", e.message)
        } catch (e: Exception) {
            lastError = e.javaClass.simpleName
            logger.warn("Unexpected error while refreshing squad membership cache", e)
        } finally {
            refreshInProgress.set(false)
        }
    }
}
