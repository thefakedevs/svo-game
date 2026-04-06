package ru.lavafrai.svogame.duelpit

import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.event.TickEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import org.slf4j.Logger
import redis.clients.jedis.JedisPooled
import ru.lavafrai.svogame.shared.redis.RedisPaths

/**
 * После переключения с прокси на лобби Velocity ставит ключ Redis — телепорт на спавн overworld.
 */
class DuelLobbySpawnListener(
    private val jedis: JedisPooled,
    private val logger: Logger,
) {
    @SubscribeEvent
    fun onPlayerTick(event: TickEvent.PlayerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        if (!event.side.isServer) return
        val player = event.player as? ServerPlayer ?: return
        if (player.tickCount % 5 != 0) return
        val key = RedisPaths.DUEL_LOBBY_SPAWN_TELEPORT_PREFIX + player.uuid
        try {
            if (jedis.get(key) != null) {
                jedis.del(key)
                DuelPitTeleport.teleportToOverworldSpawn(player)
            }
        } catch (e: Exception) {
            logger.warn("[duel_pit] lobby spawn teleport: {}", e.message)
        }
    }
}
