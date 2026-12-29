package ru.lavafrai.svogame.velocity.util

import redis.clients.jedis.JedisPooled
import ru.lavafrai.svogame.shared.models.configs.SvoVelocityConfig
import ru.lavafrai.svogame.shared.redis.matchRedisPool

/**
 * Holds [JedisPooled] for the Redis URL from [VelocityConfigHolder]; swap pool on config reload.
 */
class JedisConnectionHolder(private val configHolder: VelocityConfigHolder) {
    private var pool: JedisPooled = matchRedisPool(configHolder.config.redisUrl, configHolder.config.timeouts)

    @Synchronized
    fun pooled(): JedisPooled = pool

    @Synchronized
    fun reconfigure(next: SvoVelocityConfig) {
        val old = pool
        pool = matchRedisPool(next.redisUrl, next.timeouts)
        runCatching { old.close() }
    }
}
