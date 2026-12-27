package ru.lavafrai.svogame.gameMod.shared.platform

import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerBossEvent
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.BossEvent
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns keyed, tick-driven server boss bars.
 *
 * Gameplay/presentation use cases provide desired state; this helper owns the
 * Minecraft ServerBossEvent lifecycle and player attachment cleanup.
 */
class ServerBossBarRegistry {
    private val bars = ConcurrentHashMap<String, ServerBossEvent>()

    fun render(
        key: String,
        name: Component,
        color: BossEvent.BossBarColor,
        progress: Float,
        players: Collection<ServerPlayer>,
    ) {
        val boss = bars.computeIfAbsent(key) {
            ServerBossEvent(name, color, BossEvent.BossBarOverlay.PROGRESS).also { it.isVisible = true }
        }
        boss.isVisible = true
        boss.name = name
        boss.color = color
        boss.progress = progress.coerceIn(0.0f, 1.0f)
        boss.removeAllPlayers()
        players.forEach(boss::addPlayer)
    }

    fun clear(key: String) {
        bars.remove(key)?.let { boss ->
            boss.isVisible = false
            boss.removeAllPlayers()
        }
    }

    fun clearAll() {
        bars.keys.toList().forEach(::clear)
    }
}
