package ru.lavafrai.svogame.velocity.backend

import com.velocitypowered.api.proxy.ProxyServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.velocity.matchmaking.Matchmaker
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds

/** A reader sees one complete backend response, including explicit non-members. */
internal data class SquadDirectory(
    val rows: List<SquadByUsersResponse> = emptyList(),
    val byUser: Map<UUID, String> = emptyMap(),
    val observed: Set<UUID> = emptySet(),
) {
    /** Replace only queried connections. A late JOIN can finish its lookup while a batch is in flight. */
    fun updated(users: Set<UUID>, response: List<SquadByUsersResponse>): SquadDirectory {
        val fresh = Matchmaker.membership(users.map(::PlayerId), response).mapKeys { it.key.uuid }
        val remaining = observed - users
        val retained = byUser.filterKeys { it in remaining }
        val groups = (response + if (retained.isEmpty()) emptyList() else rows)
            .groupBy { it.squad.id }
        val merged = groups.mapNotNull { (id, entries) ->
            val members = entries.flatMap { it.matchedUsers }.distinctBy { it.id }.filter {
                val uuid = UUID.fromString(it.id)
                (fresh[uuid] ?: retained[uuid]) == id
            }
            if (members.isEmpty()) null else entries.first().copy(matchedUsers = members)
        }
        return SquadDirectory(merged, retained + fresh, remaining + users)
    }
}

class SquadMembershipCache(
    private val server: ProxyServer,
    private val squadBackendClient: SquadBackendClient,
    private val scope: CoroutineScope,
    private val logger: Logger,
    private val holder: ru.lavafrai.svogame.velocity.util.VelocityConfigHolder,
) {
    @Volatile internal var directory = SquadDirectory()
        private set
    val rows get() = directory.rows
    @Volatile var lastError: String? = null
        private set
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

    @Synchronized fun remove(uuid: UUID) {
        directory = directory.copy(byUser = directory.byUser - uuid, observed = directory.observed - uuid)
    }

    fun areInSameSquad(first: UUID, second: UUID): Boolean {
        val squadByUser = directory.byUser
        val firstSquad = squadByUser[first] ?: return false
        val secondSquad = squadByUser[second] ?: return false
        return firstSquad == secondSquad
    }

    fun getSquadId(uuid: UUID): String? = directory.byUser[uuid]

    /** The first JOIN can beat the debounced refresh. Only command workers call this method. */
    fun forAssignment(uuid: UUID): String? {
        val current = directory
        if (uuid in current.observed) return current.byUser[uuid]
        return try {
            val player = server.getPlayer(uuid).orElse(null) ?: return null
            val response = squadBackendClient.getSquadsByUsers(listOf(uuid))
            synchronized(this) {
                if (uuid !in directory.observed && server.getPlayer(uuid).orElse(null) === player) {
                    directory = directory.updated(setOf(uuid), response)
                }
                directory.byUser[uuid]
            }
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
                synchronized(this) { directory = SquadDirectory() }
                return
            }

            val responses = squadBackendClient.getSquadsByUsers(onlineUuids.toList())
            synchronized(this) {
                val connected = onlinePlayers.filter { server.getPlayer(it.uniqueId).orElse(null) === it }
                    .mapTo(mutableSetOf()) { it.uniqueId }
                directory = directory.updated(connected, responses)
            }
            lastError = null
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
