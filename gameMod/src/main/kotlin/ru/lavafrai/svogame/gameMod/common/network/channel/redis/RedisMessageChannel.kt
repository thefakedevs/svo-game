package ru.lavafrai.svogame.gameMod.common.network.channel.redis

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.slf4j.Logger
import redis.clients.jedis.Jedis
import redis.clients.jedis.JedisPooled
import redis.clients.jedis.JedisPubSub
import ru.lavafrai.svogame.gameMod.common.network.channel.ChannelMessage
import ru.lavafrai.svogame.gameMod.common.network.channel.MessageChannel

class RedisMessageChannel(
    private val redisUrl: String,
    private val scope: CoroutineScope,
    private val logger: Logger,
    private val subscribedTopics: List<String>,
) : MessageChannel {
    override val messages = Channel<ChannelMessage>(Channel.UNLIMITED)
    private val jedis = JedisPooled(redisUrl)

    init {
        if (subscribedTopics.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                subscribe()
            }
        }
    }

    override fun publish(topic: String, payload: String) {
        jedis.publish(topic, payload)
    }

    override fun set(key: String, value: String) {
        jedis.set(key, value)
    }

    override fun get(key: String): String? = jedis.get(key)

    override fun delete(key: String) {
        jedis.del(key)
    }

    private fun subscribe() {
        try {
            logger.info("Starting Redis message channel on $redisUrl for ${subscribedTopics.joinToString()}")
            val subscriber = object : JedisPubSub() {
                override fun onMessage(channel: String, message: String) {
                    scope.launch {
                        messages.send(ChannelMessage(channel, message))
                    }
                }
            }
            Jedis(redisUrl).use { subscriberJedis ->
                subscriberJedis.subscribe(subscriber, *subscribedTopics.toTypedArray())
            }
        } catch (e: Exception) {
            logger.error("Redis message channel subscription failed/ended: ${e.message}", e)
        }
    }
}
