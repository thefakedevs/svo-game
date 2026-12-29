package ru.lavafrai.svogame.gameMod.common.network.channel.redis

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.redis.listenRedis
import ru.lavafrai.svogame.shared.redis.matchRedisPool
import ru.lavafrai.svogame.gameMod.common.network.channel.ChannelMessage
import ru.lavafrai.svogame.gameMod.common.network.channel.MessageChannel

class RedisMessageChannel(
    private val redisUrl: String,
    private val scope: CoroutineScope,
    private val logger: Logger,
    private val subscribedTopics: List<String>,
    private val config: ru.lavafrai.svogame.gameMod.common.config.ServerConfig,
) : MessageChannel {
    override val messages = Channel<ChannelMessage>(Channel.UNLIMITED)
    private val jedis = matchRedisPool(redisUrl, config.redisTimeouts)

    private val reader = scope.listenRedis({ redisUrl }, subscribedTopics, logger,
        { config.redisTimeouts }, { config.redisRecovery }) { topic, payload ->
        messages.trySend(ChannelMessage(topic, payload))
    }

    override fun close() {
        reader.cancel()
        messages.close()
        jedis.close()
    }

    override fun publish(topic: String, payload: String) {
        jedis.publish(topic, payload)
    }

    override fun set(key: String, value: String) {
        jedis.set(key, value)
    }

    override fun get(key: String): String? = jedis.get(key)

    // Do not leave an active checkpoint after making the final score visible to Velocity.
    override fun complete(stateKey: String, resultKey: String, data: String) {
        jedis.multi().use { tx ->
            tx.setex(resultKey, config.resultRetentionSeconds, data)
            tx.del(stateKey)
            val replies = tx.exec()
            check(replies != null && replies.size == 2 && replies.none { it is Throwable })
        }
    }

    override fun delete(key: String) {
        jedis.del(key)
    }
}
