package ru.lavafrai.svogame.velocity.connector.impl

import eu.vendeli.rethis.ReThis
import redis.requestResponse
import ru.lavafrai.svogame.velocity.connector.DomainErrors
import ru.lavafrai.svogame.velocity.connector.GameServerConnector
import kotlin.time.Duration.Companion.seconds

class RedisGameServerConnectorImpl(
    val redis: ReThis,
) : GameServerConnector {
    override suspend fun pregameWipe(map: String): Result<Unit> {
        return redis.requestResponse(
            requestChannel = PREGAME_WIPE_REQUEST_CHANNEL,
            responseChannel = PREGAME_WIPE_RESPONSE_CHANNEL,
            requestMessage = map,
            timeout = PREGAME_WIPE_TIMEOUT,
            onTimeoutError = { DomainErrors.NoResponseFromGameServer() },
            transform = { message ->
                when (message) {
                    "OK" -> Result.success(Unit)
                    "MAP_NOT_FOUND" -> Result.failure(DomainErrors.MapNotFound())
                    else -> Result.failure(DomainErrors.PregameWipeFailed("Unknown response from game server: $message"))
                }
            }
        )
    }

    companion object {
        private const val REQUEST_CHANNEL = "svo:game:request"
        private const val RESPONSE_CHANNEL = "svo:velocity:response"
        private val PREGAME_WIPE_TIMEOUT = 50.seconds
        private const val PREGAME_WIPE_REQUEST_CHANNEL = "$REQUEST_CHANNEL:pregame_wipe"
        private const val PREGAME_WIPE_RESPONSE_CHANNEL = "$RESPONSE_CHANNEL:pregame_wipe"
    }
}
