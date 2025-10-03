package ru.lavafrai.svogame.velocity.connector.impl

import eu.vendeli.rethis.ReThis
import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import ru.lavafrai.svogame.shared.models.responses.PregameWipeResponse
import ru.lavafrai.svogame.shared.models.responses.PrepareGameResponse
import ru.lavafrai.svogame.velocity.util.requestResponse
import ru.lavafrai.svogame.velocity.connector.DomainErrors
import ru.lavafrai.svogame.velocity.connector.GameServerConnector
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class RedisGameServerConnectorImpl(
    val redis: ReThis,
    val json: Json,
) : GameServerConnector {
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
        private const val REQUEST_CHANNEL = "svo:game:request"
        private const val RESPONSE_CHANNEL = "svo:velocity:response"
        private val PREGAME_WIPE_TIMEOUT = 50.seconds
        private val PREPARE_GAME_TIMEOUT = 10.seconds
        private const val PREGAME_WIPE_REQUEST_CHANNEL = "$REQUEST_CHANNEL:pregame_wipe"
        private const val PREGAME_WIPE_RESPONSE_CHANNEL = "$RESPONSE_CHANNEL:pregame_wipe"
        private const val PREPARE_GAME_REQUEST_CHANNEL = "$REQUEST_CHANNEL:prepare_game"
        private const val PREPARE_GAME_RESPONSE_CHANNEL = "$RESPONSE_CHANNEL:prepare_game"
    }
}
