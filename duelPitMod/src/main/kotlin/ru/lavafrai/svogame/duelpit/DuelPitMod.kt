package ru.lavafrai.svogame.duelpit

import kotlinx.serialization.json.Json
import net.minecraftforge.common.MinecraftForge
import redis.clients.jedis.JedisPooled
import net.minecraftforge.event.server.ServerStartedEvent
import net.minecraftforge.event.server.ServerStoppingEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.common.Mod
import net.minecraftforge.fml.loading.FMLEnvironment
import org.slf4j.LoggerFactory

@Mod(DuelPitMod.MOD_ID)
class DuelPitMod {
    private val log = LoggerFactory.getLogger("duel_pit")
    private var jedisPool: JedisPooled? = null

    init {
        MinecraftForge.EVENT_BUS.register(this)
    }

    @SubscribeEvent
    fun onServerStarted(event: ServerStartedEvent) {
        if (!FMLEnvironment.dist.isDedicatedServer) return
        val config = loadDuelPitModConfig() ?: run {
            log.error("[duel_pit] No config — mod disabled")
            return
        }
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val jedis = JedisPooled(config.redisUrl).also { jedisPool = it }
        MinecraftForge.EVENT_BUS.register(DuelPitSensor(event.server, jedis, json, log, config.particles))
        MinecraftForge.EVENT_BUS.register(DuelLeaderboardHologram(event.server, jedis, json, log))
        MinecraftForge.EVENT_BUS.register(DuelLobbySpawnListener(jedis, log))
        log.info("[duel_pit] Pit sensor + leaderboard hologram + lobby spawn listener registered")
    }

    @SubscribeEvent
    fun onServerStopping(@Suppress("UNUSED_PARAMETER") event: ServerStoppingEvent) {
        jedisPool?.let { pool ->
            runCatching { pool.close() }
            jedisPool = null
            log.info("[duel_pit] Redis pool closed")
        }
    }

    companion object {
        const val MOD_ID: String = "duel_pit"
    }
}
