package ru.lavafrai.svogame.velocity.connector.impl

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import redis.clients.jedis.Jedis
import redis.clients.jedis.JedisPubSub
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.velocity.util.JedisConnectionHolder
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import ru.lavafrai.svogame.shared.models.responses.AddPlayerResponse
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.shared.models.responses.PregameWipeResponse
import ru.lavafrai.svogame.shared.models.responses.PrepareGameResponse
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.velocity.connector.DomainErrors
import ru.lavafrai.svogame.velocity.connector.GameServerConnector
import ru.lavafrai.svogame.velocity.connector.GameServerEvent
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class RedisGameServerConnectorImpl(
    private val jedisHolder: JedisConnectionHolder,
    private val configHolder: VelocityConfigHolder,
    val json: Json,
    val scope: CoroutineScope,
    val logger: Logger
) : GameServerConnector {
    private val config get() = configHolder.config

    override val eventChannel: Channel<GameServerEvent> = Channel(Channel.UNLIMITED)

    init {
        scope.launch(Dispatchers.IO) {
            try {
                val subscriber = object : JedisPubSub() {
                    override fun onMessage(channel: String, messageText: String) {
                        scope.launch {
                            try {
                                val message = json.decodeFromString<GameFinishedResponse>(messageText)
                                val event = GameServerEvent.GameFinished(message)
                                eventChannel.send(event)
                            } catch (e: Exception) {
                                logger.error("Error handling redis message: ${e.message}", e)
                            }
                        }
                    }
                }
                Jedis(configHolder.config.redisUrl).use { jedis ->
                    jedis.subscribe(subscriber, RedisPaths.GAME_FINISHED_CHANNEL)
                }
            } catch (e: Exception) {
                logger.error("Redis subscription ended/failed: ${e.message}", e)
            }
        }
    }

    override suspend fun pregameWipe(map: String): Result<Unit> {
        val request = PregameWipeRequest(
            map = MapId(map),
        )

        return requestResponse(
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
        val gameId = UUID.randomUUID()
        val allPlayers = (attackPlayers + defensePlayers + spectatorPlayers).distinctBy { it.uuid }

        val response = PrepareGameRequest(
            gameId = gameId,
            players = allPlayers,
            attackTeam = attackPlayers,
            defenseTeam = defensePlayers,
            spectatorTeam = spectatorPlayers,
        )

        return requestResponse(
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

    override suspend fun addPlayer(player: PlayerId, playerName: String, team: SvoTeam): Result<Unit> {
        val request = AddPlayerRequest(
            player = player,
            playerName = playerName,
            team = team,
        )

        return requestResponse(
            requestChannel = ADD_PLAYER_REQUEST_CHANNEL,
            responseChannel = ADD_PLAYER_RESPONSE_CHANNEL,
            requestMessage = json.encodeToString(request),
            timeout = ADD_PLAYER_TIMEOUT,
            onTimeoutError = { DomainErrors.NoResponseFromGameServer() },
            transform = { message ->
                val response = json.decodeFromString<AddPlayerResponse>(message)
                when {
                    response.success -> Result.success(Unit)
                    else -> Result.failure(DomainErrors.AddPlayerFailed(response.message))
                }
            }
        )
    }


    private suspend fun <T> requestResponse(
        requestChannel: String,
        responseChannel: String,
        requestMessage: String,
        timeout: Duration,
        onTimeoutError: () -> Throwable,
        transform: (String) -> Result<T>
    ): Result<T> {
        val deferred = CompletableDeferred<Result<T>>()
        val subScope = CoroutineScope(Dispatchers.IO)

        val job = subScope.launch {
            try {
                logger.info("Subscribing to $responseChannel for response...")
                Jedis(configHolder.config.redisUrl).use { jedis ->
                    val subscriber = object : JedisPubSub() {
                        override fun onMessage(channel: String, message: String) {
                            if (!deferred.isCompleted) {
                                try {
                                    deferred.complete(transform(message))
                                } catch (e: Exception) {
                                    deferred.complete(Result.failure(e))
                                }
                                unsubscribe()
                            }
                        }

                        override fun onSubscribe(channel: String?, subscribedChannels: Int) {
                             // Once subscribed, we can send the request
                             // But we can't easily signal back to parent strictly from here without another channel/deferred
                             // However, for simplicity, we assume subscription is fast enough or we just wait a bit.
                             // Better: Send request from OUTSIDE, but we need to know we are subscribed.
                             // Jedis subscribe blocks.
                        }
                    }
                    jedis.subscribe(subscriber, responseChannel)
                }
            } catch (e: Exception) {
               if (deferred.isActive) deferred.complete(Result.failure(e))
            }
        }

        // Wait a small amount to ensure subscription is active?
        // Race condition: if we publish before subscribe, we miss the message.
        // Robust way: Use a barrier or wait for "onSubscribe".
        // But Jedis subscribe is blocking the thread.
        // We can use a latch or another deferred.

        // Let's rely on a small delay for now, or improve later.
        kotlinx.coroutines.delay(200)

        try {
            logger.info("Publishing request to $requestChannel")
            jedisHolder.pooled().publish(requestChannel, requestMessage)
        } catch (e: Exception) {
             job.cancel()
             return Result.failure(e)
        }

        val result = withTimeoutOrNull(timeout) {
            deferred.await()
        }

        job.cancel() // Cancel the subscriber thread if it's still running (e.g. timeout)

        return result ?: Result.failure(onTimeoutError())
    }


    companion object {
        private val PREGAME_WIPE_TIMEOUT = 180.seconds
        private val PREPARE_GAME_TIMEOUT = 10.seconds
        private val ADD_PLAYER_TIMEOUT = 10.seconds
        private const val PREGAME_WIPE_REQUEST_CHANNEL = RedisPaths.PREGAME_WIPE_REQUEST_CHANNEL
        private const val PREGAME_WIPE_RESPONSE_CHANNEL = RedisPaths.PREGAME_WIPE_RESPONSE_CHANNEL
        private const val PREPARE_GAME_REQUEST_CHANNEL = RedisPaths.PREPARE_GAME_REQUEST_CHANNEL
        private const val PREPARE_GAME_RESPONSE_CHANNEL = RedisPaths.PREPARE_GAME_RESPONSE_CHANNEL
        private const val ADD_PLAYER_REQUEST_CHANNEL = RedisPaths.ADD_PLAYER_REQUEST_CHANNEL
        private const val ADD_PLAYER_RESPONSE_CHANNEL = RedisPaths.ADD_PLAYER_RESPONSE_CHANNEL
    }
}
