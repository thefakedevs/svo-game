package ru.lavafrai.svogame.velocity.connector.channel.redis

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.redis.listenRedis
import ru.lavafrai.svogame.shared.redis.readRedisSubscription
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
        if (subscribedTopics.isNotEmpty())
            scope.listenRedis({ configHolder.config.redisUrl }, subscribedTopics, logger,
                { configHolder.config.timeouts }, { configHolder.config.recovery }) { topic, payload ->
                messages.trySend(ChannelMessage(topic, payload))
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
                readRedisSubscription(configHolder.config.redisUrl, listOf(responseTopic), timeouts = configHolder.config.timeouts,
                    onReady = { subscribed.complete(Unit) },
                    receive = { _, payload -> deferred.complete(payload) })
            } catch (e: Exception) {
                subscribed.completeExceptionally(e)
                deferred.completeExceptionally(e)
            }
        }
        return try {
            withTimeoutOrNull(timeout) {
                subscribed.await()
                check(jedisHolder.pooled().publish(requestTopic, payload) > 0) { "Сервер игры не подключён к Redis" }
                deferred.await()
            }
        } finally {
            subscribed.cancel()
            job.cancel()
        }
    }
}
