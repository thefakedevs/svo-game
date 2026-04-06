package ru.lavafrai.svogame.velocity.duel

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import ru.lavafrai.svogame.velocity.util.JedisConnectionHolder
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import ru.lavafrai.svogame.shared.redis.RedisPaths

class DuelPitRegionPublisher(
    private val jedisHolder: JedisConnectionHolder,
    private val configHolder: VelocityConfigHolder,
    private val json: Json,
    private val logger: Logger,
) {
    private val config get() = configHolder.config

    fun publishPitRegionIfEnabled() {
        if (!config.duel.enabled) {
            logger.info("Duel pit region not published (duel.enabled=false)")
            return
        }
        val payload = json.encodeToString(config.duel.pit.normalized())
        jedisHolder.pooled().set(RedisPaths.DUEL_PIT_REGION_KEY, payload)
        logger.info("Published duel pit region to Redis key {}", RedisPaths.DUEL_PIT_REGION_KEY)
    }
}
