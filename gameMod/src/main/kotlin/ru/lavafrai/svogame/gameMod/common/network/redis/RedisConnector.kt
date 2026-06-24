package ru.lavafrai.svogame.gameMod.common.network.redis

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.common.network.EventServerCommand
import ru.lavafrai.svogame.gameMod.common.network.NetworkConnector
import ru.lavafrai.svogame.gameMod.common.network.channel.MessageChannel
import ru.lavafrai.svogame.gameMod.common.network.channel.redis.RedisMessageChannel
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.EventServerCapabilities
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.EditStopRequest
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import ru.lavafrai.svogame.shared.models.responses.AddPlayerResponse
import ru.lavafrai.svogame.shared.models.responses.EditStopResponse
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.shared.models.responses.PregameWipeResponse
import ru.lavafrai.svogame.shared.models.responses.PrepareGameResponse
import ru.lavafrai.svogame.shared.redis.RedisPaths

class RedisConnector(
    val config: ServerConfig,
    val scope: CoroutineScope,
    val json: Json,
    val logger: Logger,
    private val channel: MessageChannel = RedisMessageChannel(
        redisUrl = config.redisUrl,
        scope = scope,
        logger = logger,
        subscribedTopics = listOf(
            PREGAME_WIPE_REQUEST_CHANNEL,
            PREPARE_GAME_REQUEST_CHANNEL,
            ADD_PLAYER_REQUEST_CHANNEL,
            EDIT_STOP_REQUEST_CHANNEL,
        ),
    ),
): NetworkConnector {
    override val events = Channel<EventServerCommand>()

    init {
        scope.launch {
            for (message in channel.messages) {
                try {
                    when (message.topic) {
                        PREGAME_WIPE_REQUEST_CHANNEL -> {
                            val request = json.decodeFromString<PregameWipeRequest>(message.payload)
                            events.send(EventServerCommand.WipeRequest(request))
                        }
                        PREPARE_GAME_REQUEST_CHANNEL -> {
                            val request = json.decodeFromString<PrepareGameRequest>(message.payload)
                            events.send(EventServerCommand.PrepareGame(request))
                        }
                        ADD_PLAYER_REQUEST_CHANNEL -> {
                            val request = json.decodeFromString<AddPlayerRequest>(message.payload)
                            events.send(EventServerCommand.AddPlayer(request))
                        }
                        EDIT_STOP_REQUEST_CHANNEL -> {
                            val request = json.decodeFromString<EditStopRequest>(message.payload)
                            events.send(EventServerCommand.EditStop(request))
                        }
                    }
                } catch (e: SerializationException) {
                    onSerializationError(e)
                } catch (e: Exception) {
                    logger.error("Error handling event-server message: ${e.message}", e)
                }
            }
        }
    }

    override fun publishCapabilities(capabilities: EventServerCapabilities) {
        channel.set(EVENT_SERVER_CAPABILITIES_KEY, json.encodeToString(capabilities))
    }

    override fun respondWipe(success: Boolean, message: String?) {
        val response = PregameWipeResponse(
            success = success,
            message = message,
        )
        val responseText = json.encodeToString(response)
        channel.publish(PREGAME_WIPE_RESPONSE_CHANNEL, responseText)
    }

    override fun respondWipeCompleted() {
        respondWipe(success = true, message = null)
    }

    override fun respondGamePrepared(success: Boolean, message: String?, ongoingGame: OngoingGame?) {
        val response = PrepareGameResponse(success = success, message = message, game = ongoingGame)
        val responseText = json.encodeToString(response)
        channel.publish(PREPARE_GAME_RESPONSE_CHANNEL, responseText)
    }

    override fun respondAddPlayer(success: Boolean, message: String?) {
        val response = AddPlayerResponse(success = success, message = message)
        val responseText = json.encodeToString(response)
        channel.publish(ADD_PLAYER_RESPONSE_CHANNEL, responseText)
    }

    override fun respondEditStopped(success: Boolean, message: String?) {
        val response = EditStopResponse(success = success, message = message)
        val responseText = json.encodeToString(response)
        channel.publish(EDIT_STOP_RESPONSE_CHANNEL, responseText)
    }

    override fun respondGameFinished(wonTeam: SvoTeam?, ongoingGame: OngoingGame) {
        val response = GameFinishedResponse(
            winner = wonTeam,
            game = ongoingGame,
        )
        val responseText = json.encodeToString(response)
        channel.publish(GAME_FINISHED_CHANNEL, responseText)
    }

    override fun clearState() {
        channel.delete(SERVER_STATE_PATH)
    }

    fun onSerializationError(e: Throwable) {
        logger.error("Redis serialization error: ${e.message}", e)
    }

    override fun storeState(
        state: GameServerState,
    ) {
        val stateText = json.encodeToString(state)
        channel.set(SERVER_STATE_PATH, stateText)
    }

    override fun loadStateOrNull(): GameServerState {
        val stateText = channel.get(SERVER_STATE_PATH) ?: return GameServerState.Idle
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
        const val EDIT_STOP_REQUEST_CHANNEL = RedisPaths.EDIT_STOP_REQUEST_CHANNEL
        const val EDIT_STOP_RESPONSE_CHANNEL = RedisPaths.EDIT_STOP_RESPONSE_CHANNEL
        const val GAME_FINISHED_CHANNEL = RedisPaths.GAME_FINISHED_CHANNEL
        const val SERVER_STATE_PATH = RedisPaths.SERVER_STATE_PATH
        const val EVENT_SERVER_CAPABILITIES_KEY = RedisPaths.EVENT_SERVER_CAPABILITIES_KEY
    }
}

