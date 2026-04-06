package ru.lavafrai.svogame.velocity.duel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import ru.lavafrai.svogame.velocity.util.JedisConnectionHolder
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import ru.lavafrai.svogame.shared.models.duel.DuelLeaderboardSnapshot
import ru.lavafrai.svogame.shared.redis.RedisPaths
import kotlin.time.Duration.Companion.seconds

/**
 * Публикует в Redis конфиг голограммы и снимок топа по винрейту (матчи / победы / поражения с [DuelStatsStore]).
 */
class DuelLeaderboardPublisher(
    private val jedisHolder: JedisConnectionHolder,
    private val configHolder: VelocityConfigHolder,
    private val duelStats: DuelStatsStore,
    private val json: Json,
    private val logger: Logger,
    private val scope: CoroutineScope,
) {
    private val config get() = configHolder.config

    fun start() {
        publishConfig()
        publishSnapshot()
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(60.seconds)
                publishSnapshot()
            }
        }
    }

    fun publishConfig() {
        try {
            val payload = json.encodeToString(config.duel.leaderboard)
            jedisHolder.pooled().set(RedisPaths.DUEL_LEADERBOARD_CONFIG_KEY, payload)
            logger.info("Published duel leaderboard config to Redis key {}", RedisPaths.DUEL_LEADERBOARD_CONFIG_KEY)
        } catch (e: Exception) {
            logger.warn("Failed to publish duel leaderboard config: {}", e.message)
        }
    }

    fun publishSnapshot() {
        scope.launch(Dispatchers.IO) {
            try {
                val lb = config.duel.leaderboard
                val snapshot = if (!lb.enabled) {
                    DuelLeaderboardSnapshot(title = lb.title, entries = emptyList())
                } else {
                    val entries = duelStats.topLeaderboardEntries(
                        lb.topCount.coerceIn(1, 100),
                        lb.minGamesPlayed.coerceAtLeast(1),
                    )
                    DuelLeaderboardSnapshot(title = lb.title, entries = entries)
                }
                jedisHolder.pooled().set(
                    RedisPaths.DUEL_LEADERBOARD_SNAPSHOT_KEY,
                    json.encodeToString(snapshot),
                )
            } catch (e: Exception) {
                logger.warn("Failed to publish duel leaderboard snapshot: {}", e.message)
            }
        }
    }
}
