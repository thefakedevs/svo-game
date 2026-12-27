package ru.lavafrai.svogame.velocity.util

import redis.clients.jedis.JedisPooled
import ru.lavafrai.svogame.shared.redis.matchRedisPool

/**
 * Holds [JedisPooled] for the Redis URL from [VelocityConfigHolder]; swap pool on config reload.
 */
class JedisConnectionHolder(private val configHolder: VelocityConfigHolder) {
    private var pool: JedisPooled = matchRedisPool(configHolder.config.redisUrl)

    @Synchronized
    fun pooled(): JedisPooled = pool

    @Synchronized
    fun reloadAfterConfigChange() {
        val url = configHolder.config.redisUrl
        val old = pool
        pool = matchRedisPool(url)
        runCatching { old.close() }
    }
}
