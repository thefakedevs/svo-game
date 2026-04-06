package ru.lavafrai.svogame.velocity.util

import redis.clients.jedis.JedisPooled

/**
 * Holds [JedisPooled] for the Redis URL from [VelocityConfigHolder]; swap pool on config reload.
 */
class JedisConnectionHolder(private val configHolder: VelocityConfigHolder) {
    private var pool: JedisPooled = JedisPooled(configHolder.config.redisUrl)

    @Synchronized
    fun pooled(): JedisPooled = pool

    @Synchronized
    fun reloadAfterConfigChange() {
        val url = configHolder.config.redisUrl
        val old = pool
        pool = JedisPooled(url)
        runCatching { old.close() }
    }
}
