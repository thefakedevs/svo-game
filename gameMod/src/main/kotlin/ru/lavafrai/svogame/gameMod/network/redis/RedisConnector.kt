package ru.lavafrai.svogame.gameMod.network.redis

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import redis.clients.jedis.Jedis
import redis.clients.jedis.JedisPooled
import redis.clients.jedis.JedisPubSub
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.network.NetworkConnector
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import ru.lavafrai.svogame.shared.models.responses.AddPlayerResponse
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.shared.models.responses.PregameWipeResponse
import ru.lavafrai.svogame.shared.models.responses.PrepareGameResponse
import ru.lavafrai.svogame.shared.redis.RedisPaths

class RedisConnector(
    val config: ServerConfig,
    val scope: CoroutineScope,
    val json: Json,
    val logger: Logger,
): NetworkConnector {
    override val events = Channel<RedisIncomingEvent>()
    val jedis: JedisPooled = JedisPooled(config.redisUrl)

    init {
        scope.launch(Dispatchers.IO) {
            try {
                logger.info("Starting Redis subscriber on ${config.redisUrl}")
                val subscriber = object : JedisPubSub() {
                    override fun onMessage(channel: String, messageText: String) {
                        scope.launch {
                            try {
                                when (channel) {
                                    PREGAME_WIPE_REQUEST_CHANNEL -> {
                                        val message = json.decodeFromString<PregameWipeRequest>(messageText)
                                        events.send(RedisIncomingEvent.WipeRequest(message))
                                    }
                                    PREPARE_GAME_REQUEST_CHANNEL -> {
                                        val message = json.decodeFromString<PrepareGameRequest>(messageText)
                                        events.send(RedisIncomingEvent.PrepareGame(message))
                                    }
                                    ADD_PLAYER_REQUEST_CHANNEL -> {
                                        val message = json.decodeFromString<AddPlayerRequest>(messageText)
                                        events.send(RedisIncomingEvent.AddPlayer(message))
                                    }
                                }
                            } catch (e: SerializationException) {
                                onSerializationError(e)
                            } catch (e: Exception) {
                                logger.error("Error handling redis message: ${e.message}", e)
                            }
                        }
                    }
                }

                Jedis(config.redisUrl).use { subscriberJedis ->
                    subscriberJedis.subscribe(subscriber, PREGAME_WIPE_REQUEST_CHANNEL, PREPARE_GAME_REQUEST_CHANNEL, ADD_PLAYER_REQUEST_CHANNEL)
                }
            } catch (e: Exception) {
                logger.error("Redis subscription failed/ended: ${e.message}", e)
            }
        }
    }

    override fun respondWipeCompleted() {
        val response = PregameWipeResponse(
            success = true,
        )
        val responseText = json.encodeToString(response)
        jedis.publish(PREGAME_WIPE_RESPONSE_CHANNEL, responseText)
    }

    override fun respondGamePrepared(success: Boolean, message: String?, ongoingGame: OngoingGame?) {
        val response = PrepareGameResponse(success = success, message = message, game = ongoingGame)
        val responseText = json.encodeToString(response)
        jedis.publish(PREPARE_GAME_RESPONSE_CHANNEL, responseText)
    }

    override fun respondAddPlayer(success: Boolean, message: String?) {
        val response = AddPlayerResponse(success = success, message = message)
        val responseText = json.encodeToString(response)
        jedis.publish(ADD_PLAYER_RESPONSE_CHANNEL, responseText)
    }

    override fun respondGameFinished(wonTeam: SvoTeam?, ongoingGame: OngoingGame) {
        val response = GameFinishedResponse(
            winner = wonTeam,
            game = ongoingGame,
        )
        val responseText = json.encodeToString(response)
        jedis.publish(GAME_FINISHED_CHANNEL, responseText)
    }

    override fun clearState() {
        jedis.del(SERVER_STATE_PATH)
    }

    fun onSerializationError(e: Throwable) {
        logger.error("Redis serialization error: ${e.message}", e)
    }

    override fun storeState(
        state: GameServerState,
    ) {
        val stateText = json.encodeToString(state)
        jedis.set(SERVER_STATE_PATH, stateText)
    }

    override fun loadStateOrNull(): GameServerState {
        val stateText = jedis.get(SERVER_STATE_PATH) ?: return GameServerState.Idle
        return try {
            json.decodeFromString<GameServerState>(stateText)
        } catch (e: SerializationException) {
            onSerializationError(e)
            GameServerState.Idle
        }
    }

    companion object {
        const val PREGAME_WIPE_REQUEST_CHANNEL = RedisPaths.PREGAME_WIPE_REQUEST_CHANNEL
        const val PREGAME_WIPE_RESPONSE_CHANNEL = RedisPaths.PREGAME_WIPE_RESPONSE_CHANNEL
        const val PREPARE_GAME_REQUEST_CHANNEL = RedisPaths.PREPARE_GAME_REQUEST_CHANNEL
        const val PREPARE_GAME_RESPONSE_CHANNEL = RedisPaths.PREPARE_GAME_RESPONSE_CHANNEL
        const val ADD_PLAYER_REQUEST_CHANNEL = RedisPaths.ADD_PLAYER_REQUEST_CHANNEL
        const val ADD_PLAYER_RESPONSE_CHANNEL = RedisPaths.ADD_PLAYER_RESPONSE_CHANNEL
        const val GAME_FINISHED_CHANNEL = RedisPaths.GAME_FINISHED_CHANNEL
        const val SERVER_STATE_PATH = RedisPaths.SERVER_STATE_PATH
    }
}

