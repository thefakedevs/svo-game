package ru.lavafrai.svogame.velocity.duel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import redis.clients.jedis.Jedis
import redis.clients.jedis.JedisPubSub
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import ru.lavafrai.svogame.shared.models.duel.DuelMatchResult
import ru.lavafrai.svogame.shared.models.duel.DuelPitSnapshot
import ru.lavafrai.svogame.shared.redis.RedisPaths

class DuelRedisSubscriber(
    private val configHolder: VelocityConfigHolder,
    private val json: Json,
    private val scope: CoroutineScope,
    private val duelManager: DuelManager,
    private val logger: Logger,
) {
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return

        val config = configHolder.config
        if (!config.duel.enabled) {
            logger.info("Duel Redis subscriber not started (duel.enabled=false)")
            return
        }
        job = scope.launch(Dispatchers.IO) {
            try {
                val subscriber = object : JedisPubSub() {
                    override fun onMessage(channel: String, messageText: String) {
                        scope.launch {
                            try {
                                when (channel) {
                                    RedisPaths.DUEL_PIT_SNAPSHOT_CHANNEL -> {
                                        val snap = json.decodeFromString<DuelPitSnapshot>(messageText)
                                        duelManager.onPitSnapshot(snap)
                                    }
                                    RedisPaths.DUEL_MATCH_RESULT_CHANNEL -> {
                                        val res = json.decodeFromString<DuelMatchResult>(messageText)
                                        duelManager.onMatchResult(res)
                                    }
                                }
                            } catch (e: Exception) {
                                logger.error("Duel Redis message error: {}", e.message, e)
                            }
                        }
                    }
                }
                Jedis(config.redisUrl).use { j ->
                    j.subscribe(
                        subscriber,
                        RedisPaths.DUEL_PIT_SNAPSHOT_CHANNEL,
                        RedisPaths.DUEL_MATCH_RESULT_CHANNEL,
                    )
                }
            } catch (e: Exception) {
                logger.error("Duel Redis subscription ended: {}", e.message, e)
            }
        }
    }
}
