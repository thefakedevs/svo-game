package ru.lavafrai.svogame.velocity.match

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.shared.redis.listenRedis
import java.util.UUID

/** Trusted server-to-server API. Only lobby state is exposed, never the full roster or editor paths. */
internal class LobbyEndpoint(private val coordinator: MatchCoordinator) {
    private val format = Json { encodeDefaults = true }
    private val history = linkedMapOf<String, Pair<LobbyRequest, LobbyResponse>>()

    fun start() = with(coordinator) {
        val inbox = Channel<String>(config.tuning.requestHistorySize)
        scope.listenRedis({ config.redisUrl }, listOf(RedisPaths.LOBBY_REQUEST), logger,
            { config.timeouts }, { config.recovery }) { _, raw ->
            if (!inbox.trySend(raw).isSuccess) logger.warn("Lobby inbox is full")
        }
        scope.launch {
            for (raw in inbox) {
                try {
                    val request = format.decodeFromString<LobbyRequest>(raw)
                    require(UUID.fromString(request.requestId).toString() == request.requestId)
                    val response = handle(request)
                    plugin.jedisHolder.pooled().publish(RedisPaths.reply(RedisPaths.LOBBY_RESPONSE, request.requestId),
                        format.encodeToString(response))
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { logger.warn("Rejected lobby message ({})", e.javaClass.simpleName) }
            }
        }
    }

    suspend fun handle(request: LobbyRequest): LobbyResponse = coordinator.serial {
        val now = System.currentTimeMillis()
        val tolerance = config.timeouts.lobbyRequestSeconds * 1000L
        fun rejected(reason: String) = LobbyResponse(request.requestId, false, message = reason)
        if (!view.synced) return@serial rejected("Сверка с игровым сервером")
        if (request.issuedAtMs !in (now - tolerance)..(now + tolerance)) return@serial rejected("Запрос устарел")
        history[request.requestId]?.let { (old, response) ->
            return@serial if (old == request) response else rejected("ID запроса уже использован")
        }
        val response = try {
            val uuid = UUID.fromString(request.playerId)
            val player = requireNotNull(plugin.server.getPlayer(uuid).orElse(null)) { "Игрок вне сети" }
            val id = player.uniqueId.toPlayerId()
            if (request.action == LobbyAction.STATUS) refreshPhase() else tick()
            val status = flow.state(id, now)
            if (request.action != LobbyAction.STATUS) {
                require(id in lobby || (request.action == LobbyAction.JOIN && status.committed)) { "Игрок вне лобби" }
                require(request.action in status.actions ||
                    (request.action == LobbyAction.JOIN && (status.queued || status.committed))) { "Действие недоступно" }
            }
            when (request.action) {
                LobbyAction.STATUS -> Unit
                LobbyAction.READY -> flow.setReady(id, requireNotNull(request.ready) { "Не указана готовность" }, now)
                LobbyAction.VOTE -> flow.cast(id, request.votingId, request.preset, now)
                LobbyAction.JOIN -> join(id, request.matchId, request.team)
            }
            if (request.action != LobbyAction.STATUS) tick()
            LobbyResponse(request.requestId, true, flow.state(id, System.currentTimeMillis()))
        } catch (e: CancellationException) { throw e }
        catch (e: IllegalArgumentException) { rejected(e.message ?: "Проверьте параметры запроса") }
        catch (e: Exception) { report(e); rejected("Не удалось выполнить запрос. Перечитайте состояние") }
        history[request.requestId] = request to response
        while (history.size > config.tuning.requestHistorySize) history.remove(history.keys.first())
        response
    }
}
