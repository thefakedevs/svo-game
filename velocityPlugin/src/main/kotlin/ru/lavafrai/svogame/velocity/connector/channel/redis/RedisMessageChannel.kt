package ru.lavafrai.svogame.velocity.connector.channel.redis

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.Logger
import redis.clients.jedis.Jedis
import redis.clients.jedis.JedisPubSub
import ru.lavafrai.svogame.velocity.connector.channel.ChannelMessage
import ru.lavafrai.svogame.velocity.connector.channel.MessageChannel
import ru.lavafrai.svogame.velocity.util.JedisConnectionHolder
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import kotlin.time.Duration

class RedisMessageChannel(
    private val jedisHolder: JedisConnectionHolder,
    private val configHolder: VelocityConfigHolder,
    private val scope: CoroutineScope,
    private val logger: Logger,
    private val subscribedTopics: List<String>,
) : MessageChannel {
    override val messages = Channel<ChannelMessage>(Channel.UNLIMITED)

    init {
        if (subscribedTopics.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                subscribePermanent()
            }
        }
    }

    override fun publish(topic: String, payload: String) {
        jedisHolder.pooled().publish(topic, payload)
    }

    override fun get(key: String): String? = jedisHolder.pooled().get(key)

    override suspend fun requestResponse(
        requestTopic: String,
        responseTopic: String,
        payload: String,
        timeout: Duration,
    ): String? {
        val deferred = CompletableDeferred<String>()
        val subscribed = CompletableDeferred<Unit>()

        val job = scope.launch(Dispatchers.IO) {
            try {
                Jedis(configHolder.config.redisUrl).use { jedis ->
                    val subscriber = object : JedisPubSub() {
                        override fun onSubscribe(channel: String?, subscribedChannels: Int) {
                            subscribed.complete(Unit)
                        }

                        override fun onMessage(channel: String, message: String) {
                            if (!deferred.isCompleted) {
                                deferred.complete(message)
                            }
                            unsubscribe()
                        }
                    }
                    jedis.subscribe(subscriber, responseTopic)
                }
            } catch (e: Exception) {
                if (!deferred.isCompleted) deferred.completeExceptionally(e)
            }
        }

        return try {
            withTimeoutOrNull(timeout) {
                subscribed.await()
                publish(requestTopic, payload)
                deferred.await()
            }
        } finally {
            job.cancel()
        }
    }

    private fun subscribePermanent() {
        try {
            val redisUrl = configHolder.config.redisUrl
            logger.info("Starting Redis message channel on $redisUrl for ${subscribedTopics.joinToString()}")
            val subscriber = object : JedisPubSub() {
                override fun onMessage(channel: String, message: String) {
                    scope.launch {
                        messages.send(ChannelMessage(channel, message))
                    }
                }
            }
            Jedis(redisUrl).use { jedis ->
                jedis.subscribe(subscriber, *subscribedTopics.toTypedArray())
            }
        } catch (e: Exception) {
            logger.error("Redis message channel subscription ended/failed: ${e.message}", e)
        }
    }
}
