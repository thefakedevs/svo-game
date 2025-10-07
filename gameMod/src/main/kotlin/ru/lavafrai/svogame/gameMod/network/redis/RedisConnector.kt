package ru.lavafrai.svogame.gameMod.network.redis

import eu.vendeli.rethis.ReThis
import eu.vendeli.rethis.command.pubsub.subscribe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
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

            while (true) {
                delay(10.seconds)
            }
        }
    }

    fun onSerializationError(e: Throwable) {
        logger.error("Redis serialization error: ${e.message}", e)
    }

    companion object {
        const val PREGAME_WIPE_REQUEST_CHANNEL = "svo:game:request:pregame_wipe"
        const val PREGAME_WIPE_RESPONSE_CHANNEL = "svo:velocity:response:pregame_wipe"
    }
}