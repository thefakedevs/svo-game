package ru.lavafrai.svogame.gameMod.network.redis

import eu.vendeli.rethis.ReThis
import eu.vendeli.rethis.command.generic.del
import eu.vendeli.rethis.command.pubsub.publish
import eu.vendeli.rethis.command.pubsub.subscribe
import eu.vendeli.rethis.command.string.get
import eu.vendeli.rethis.command.string.set
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.shared.models.responses.PregameWipeResponse
import ru.lavafrai.svogame.shared.models.responses.PrepareGameResponse
import ru.lavafrai.svogame.shared.redis.RedisPaths
import kotlin.time.Duration.Companion.seconds

class RedisConnector(
    val config: ServerConfig,
    val scope: CoroutineScope,
    val json: Json,
    val logger: Logger,
) {
    val events = Channel<RedisIncomingEvent>()
    val redis: ReThis = eu.vendeli.rethis.ReThis(config.redisUrl)

    init {
        scope.launch {
            redis.subscribe(PREGAME_WIPE_REQUEST_CHANNEL) { _, messageText ->
                val message = try {
                    json.decodeFromString<PregameWipeRequest>(messageText)
                } catch (e: SerializationException) {
                    onSerializationError(e)
                    return@subscribe
                }
                events.send(RedisIncomingEvent.WipeRequest(message))
            }

            redis.subscribe(PREPARE_GAME_REQUEST_CHANNEL) { _, messageText ->
                val message = try {
                    json.decodeFromString<PrepareGameRequest>(messageText)
                } catch (e: SerializationException) {
                    onSerializationError(e)
                    return@subscribe
                }
                events.send(RedisIncomingEvent.PrepareGame(message))
            }

            while (true) {
                delay(10.seconds)
            }
        }
    }

    fun respondWipeCompleted() {
        runBlocking {
            val response = PregameWipeResponse(
                success = true,
            )
            val responseText = json.encodeToString(response)
            redis.publish(PREGAME_WIPE_RESPONSE_CHANNEL, responseText)
        }
    }

    fun respondGamePrepared(success: Boolean, message: String?, ongoingGame: OngoingGame?) {
        runBlocking {
            val response = PrepareGameResponse(success = success, message = message, game = ongoingGame)
            val responseText = json.encodeToString(response)
            redis.publish(PREPARE_GAME_RESPONSE_CHANNEL, responseText)
        }
    }

    fun respondGameFinished(wonTeam: SvoTeam?, ongoingGame: OngoingGame) {
        runBlocking {
            val response = GameFinishedResponse(
                winner = wonTeam,
                game = ongoingGame,
            )
            val responseText = json.encodeToString(response)
            redis.publish(GAME_FINISHED_CHANNEL, responseText)
        }
    }

    fun clearState() {
        runBlocking {
            redis.del(SERVER_STATE_PATH)
        }
    }

    fun onSerializationError(e: Throwable) {
        logger.error("Redis serialization error: ${e.message}", e)
    }

    fun storeState(
        state: GameServerState,
    ) {
        runBlocking {
            val stateText = json.encodeToString(state)
            redis.set(SERVER_STATE_PATH, stateText)
        }
    }

    fun loadStateOrNull(): GameServerState {
        return runBlocking {
            val stateText = redis.get(SERVER_STATE_PATH) ?: return@runBlocking GameServerState.Idle
            return@runBlocking try {
                json.decodeFromString<GameServerState>(stateText)
            } catch (e: SerializationException) {
                onSerializationError(e)
                GameServerState.Idle
            }
        }
    }

    companion object {
        const val PREGAME_WIPE_REQUEST_CHANNEL = RedisPaths.PREGAME_WIPE_REQUEST_CHANNEL
        const val PREGAME_WIPE_RESPONSE_CHANNEL = RedisPaths.PREGAME_WIPE_RESPONSE_CHANNEL
        const val PREPARE_GAME_REQUEST_CHANNEL = RedisPaths.PREPARE_GAME_REQUEST_CHANNEL
        const val PREPARE_GAME_RESPONSE_CHANNEL = RedisPaths.PREPARE_GAME_RESPONSE_CHANNEL
        const val GAME_FINISHED_CHANNEL = RedisPaths.GAME_FINISHED_CHANNEL
        const val SERVER_STATE_PATH = RedisPaths.SERVER_STATE_PATH
    }
}