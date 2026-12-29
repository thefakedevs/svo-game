package ru.lavafrai.svogame.velocity.connector.impl

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.match.EventServerPurpose
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import ru.lavafrai.svogame.velocity.util.JedisConnectionHolder
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.CancelTriggerRequest
import ru.lavafrai.svogame.shared.models.requests.CancelTriggerResponse
import ru.lavafrai.svogame.shared.models.requests.EditStopRequest
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import ru.lavafrai.svogame.shared.models.responses.AddPlayerResponse
import ru.lavafrai.svogame.shared.models.responses.EditStopResponse
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.shared.models.responses.PregameWipeResponse
import ru.lavafrai.svogame.shared.models.responses.PrepareGameResponse
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.velocity.connector.channel.MessageChannel
import ru.lavafrai.svogame.velocity.connector.channel.redis.RedisMessageChannel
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
    val logger: Logger,
    private val channel: MessageChannel = RedisMessageChannel(
        jedisHolder = jedisHolder,
        configHolder = configHolder,
        scope = scope,
        logger = logger,
        subscribedTopics = listOf(RedisPaths.GAME_FINISHED_CHANNEL, RedisPaths.TRIGGER_ROSTER_CHANGED),
    ),
) : GameServerConnector {
    override val eventChannel: Channel<GameServerEvent> = Channel(Channel.UNLIMITED)

    init {
        scope.launch {
            for (message in channel.messages) {
                if (message.topic == RedisPaths.TRIGGER_ROSTER_CHANGED) {
                    eventChannel.send(GameServerEvent.RosterChanged(message.payload))
                    continue
                }
                if (message.topic != RedisPaths.GAME_FINISHED_CHANNEL) continue
                try {
                    val event = json.decodeFromString<GameFinishedResponse>(message.payload)
                    eventChannel.send(GameServerEvent.GameFinished(event))
                } catch (e: Exception) {
                    logger.error("Error handling game-server event message: ${e.message}", e)
                }
            }
        }
    }

    override suspend fun pregameWipe(
        modeId: GameModeId,
        map: String,
        matchBootSpec: MatchBootSpec?,
        purpose: EventServerPurpose,
    ): Result<Unit> {
        val request = PregameWipeRequest(
            map = MapId(map),
            modeId = modeId,
            matchBootSpec = matchBootSpec,
            purpose = purpose,
        )

        return requestResponse(
            requestChannel = PREGAME_WIPE_REQUEST_CHANNEL,
            responseChannel = RedisPaths.reply(PREGAME_WIPE_RESPONSE_CHANNEL, matchBootSpec?.matchId?.toString()),
            requestMessage = json.encodeToString(request),
            timeout = configHolder.config.timeouts.prepareWorldSeconds.seconds,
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

    override suspend fun edit(request: EditStopRequest): Result<String> {
        requireNotNull(request.requestId)
        return requestResponse(
            RedisPaths.EDIT_REQUEST, RedisPaths.reply(RedisPaths.EDIT_RESPONSE, request.requestId),
            json.encodeToString(request), configHolder.config.timeouts.editorSeconds.seconds,
            { DomainErrors.NoResponseFromGameServer() },
        ) { message ->
            val response = json.decodeFromString<EditStopResponse>(message)
            if (response.success) Result.success(response.message.orEmpty())
            else Result.failure(IllegalStateException(response.message))
        }
    }

    override suspend fun prepareGame(
        modeId: GameModeId,
        attackPlayers: List<PlayerId>,
        defensePlayers: List<PlayerId>,
        spectatorPlayers: List<PlayerId>,
        matchBootSpec: MatchBootSpec?,
    ): Result<OngoingGame> {
        val gameId = matchBootSpec?.matchId ?: UUID.randomUUID()
        val rosterPlayers = matchBootSpec
            ?.roster
            ?.let { roster -> roster.sides.flatMap { it.players } + roster.spectators }
        val allPlayers = (rosterPlayers ?: (attackPlayers + defensePlayers + spectatorPlayers))
            .distinctBy { it.uuid }

        val response = PrepareGameRequest(
            gameId = gameId,
            modeId = modeId,
            players = allPlayers,
            attackTeam = attackPlayers,
            defenseTeam = defensePlayers,
            spectatorTeam = spectatorPlayers,
            matchBootSpec = matchBootSpec,
        )

        return requestResponse(
            requestChannel = PREPARE_GAME_REQUEST_CHANNEL,
            responseChannel = RedisPaths.reply(PREPARE_GAME_RESPONSE_CHANNEL, gameId.toString()),
            requestMessage = json.encodeToString(response),
            timeout = configHolder.config.timeouts.prepareMatchSeconds.seconds,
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

    override suspend fun control(matchId: UUID, action: String, winner: String?): Result<Unit> {
        val request = CancelTriggerRequest(matchId.toString(), UUID.randomUUID().toString(), action, winner)
        return requestResponse(
            RedisPaths.MATCH_CONTROL, RedisPaths.reply(RedisPaths.CANCEL_TRIGGER_RESPONSE, request.requestId),
            json.encodeToString(request), configHolder.config.timeouts.changePlayerSeconds.seconds, { DomainErrors.NoResponseFromGameServer() },
        ) { message ->
            val response = json.decodeFromString<CancelTriggerResponse>(message)
            if (response.success) Result.success(Unit) else Result.failure(IllegalStateException(response.message))
        }
    }

    override suspend fun changePlayer(request: AddPlayerRequest): Result<Unit> {
        require(request.matchId != null && request.sideId != null)
        return sendPlayerRequest(request.copy(requestId = UUID.randomUUID().toString()))
    }

    private suspend fun sendPlayerRequest(request: AddPlayerRequest): Result<Unit> {
        return requestResponse(
            requestChannel = ADD_PLAYER_REQUEST_CHANNEL,
            responseChannel = RedisPaths.reply(ADD_PLAYER_RESPONSE_CHANNEL, request.requestId),
            requestMessage = json.encodeToString(request),
            timeout = configHolder.config.timeouts.changePlayerSeconds.seconds,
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
        return try {
            logger.info("Publishing request to $requestChannel and awaiting $responseChannel")
            val response = channel.requestResponse(
                requestTopic = requestChannel,
                responseTopic = responseChannel,
                payload = requestMessage,
                timeout = timeout,
            )
            response?.let(transform) ?: Result.failure(onTimeoutError())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }


    companion object {
        private const val PREGAME_WIPE_REQUEST_CHANNEL = RedisPaths.PREGAME_WIPE_REQUEST_CHANNEL
        private const val PREGAME_WIPE_RESPONSE_CHANNEL = RedisPaths.PREGAME_WIPE_RESPONSE_CHANNEL
        private const val PREPARE_GAME_REQUEST_CHANNEL = RedisPaths.PREPARE_GAME_REQUEST_CHANNEL
        private const val PREPARE_GAME_RESPONSE_CHANNEL = RedisPaths.PREPARE_GAME_RESPONSE_CHANNEL
        private const val ADD_PLAYER_REQUEST_CHANNEL = RedisPaths.ADD_PLAYER_REQUEST_CHANNEL
        private const val ADD_PLAYER_RESPONSE_CHANNEL = RedisPaths.ADD_PLAYER_RESPONSE_CHANNEL
    }
}
