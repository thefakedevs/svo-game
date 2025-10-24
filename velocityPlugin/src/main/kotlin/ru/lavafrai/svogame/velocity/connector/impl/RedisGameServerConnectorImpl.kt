package ru.lavafrai.svogame.velocity.connector.impl

import eu.vendeli.rethis.ReThis
import eu.vendeli.rethis.command.pubsub.subscribe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.shared.models.responses.PregameWipeResponse
import ru.lavafrai.svogame.shared.models.responses.PrepareGameResponse
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.velocity.util.requestResponse
import ru.lavafrai.svogame.velocity.connector.DomainErrors
import ru.lavafrai.svogame.velocity.connector.GameServerConnector
import ru.lavafrai.svogame.velocity.connector.GameServerEvent
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class RedisGameServerConnectorImpl(
    val redis: ReThis,
    val json: Json,
    val scope: CoroutineScope,
) : GameServerConnector {
    override val eventChannel: Channel<GameServerEvent> = Channel(Channel.UNLIMITED)

    init {
        scope.launch {
            redis.subscribe(RedisPaths.GAME_FINISHED_CHANNEL) { _, messageText ->
                val message = try {
                    json.decodeFromString<GameFinishedResponse>(messageText)
                } catch (e: Exception) {
                    e.printStackTrace()
                    return@subscribe
                }
                val event = GameServerEvent.GameFinished(message)
                eventChannel.send(event)
            }
        }
    }

    override suspend fun pregameWipe(map: String): Result<Unit> {
        val request = PregameWipeRequest(
            map = MapId(map),
        )

        return redis.requestResponse(
            requestChannel = PREGAME_WIPE_REQUEST_CHANNEL,
            responseChannel = PREGAME_WIPE_RESPONSE_CHANNEL,
            requestMessage = json.encodeToString(request),
            timeout = PREGAME_WIPE_TIMEOUT,
            onTimeoutError = { DomainErrors.NoResponseFromGameServer() },
            transform = { message ->
                val response = json.decodeFromString<PregameWipeResponse>(message)
                when {
                    response.success -> Result.success(Unit)
                    else -> Result.failure(DomainErrors.PregameWipeFailed(response.message))
                }
            }
        )
    }

    override suspend fun prepareGame(
        attackPlayers: List<PlayerId>,
        defensePlayers: List<PlayerId>,
        spectatorPlayers: List<PlayerId>,
    ): Result<OngoingGame> {
        val gameId = Uuid.random()
        val allPlayers = (attackPlayers + defensePlayers + spectatorPlayers).distinctBy { it.uuid }

        val response = PrepareGameRequest(
            gameId = gameId,
            players = allPlayers,
            attackTeam = attackPlayers,
            defenseTeam = defensePlayers,
            spectatorTeam = spectatorPlayers,
        )

        return redis.requestResponse(
            requestChannel = PREPARE_GAME_REQUEST_CHANNEL,
            responseChannel = PREPARE_GAME_RESPONSE_CHANNEL,
            requestMessage = json.encodeToString(response),
            timeout = PREPARE_GAME_TIMEOUT,
            onTimeoutError = { DomainErrors.NoResponseFromGameServer() },
            transform = { message ->
                val response = json.decodeFromString<PrepareGameResponse>(message)
                when {
                    response.success -> Result.success(response.game ?: error("Game is null"))
                    else -> Result.failure(DomainErrors.PrepareGameFailed(response.message))
                }
            }
        )
    }

    companion object {
        private val PREGAME_WIPE_TIMEOUT = 180.seconds
        private val PREPARE_GAME_TIMEOUT = 10.seconds
        private const val PREGAME_WIPE_REQUEST_CHANNEL = RedisPaths.PREGAME_WIPE_REQUEST_CHANNEL
        private const val PREGAME_WIPE_RESPONSE_CHANNEL = RedisPaths.PREGAME_WIPE_RESPONSE_CHANNEL
        private const val PREPARE_GAME_REQUEST_CHANNEL = RedisPaths.PREPARE_GAME_REQUEST_CHANNEL
        private const val PREPARE_GAME_RESPONSE_CHANNEL = RedisPaths.PREPARE_GAME_RESPONSE_CHANNEL
    }
}
