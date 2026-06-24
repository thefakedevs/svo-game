package ru.lavafrai.svogame.gameMod.shared.platform

import kotlinx.coroutines.delay
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerBossEvent
import net.minecraft.world.BossEvent
import java.util.UUID
import kotlin.time.Duration

/**
 * Owns the Minecraft lifecycle of a temporary server boss bar.
 *
 * Callers describe only state and presentation; player attachment, cleanup and
 * coroutine cadence are kept out of gameplay use cases.
 */
class ServerBossBarTask(
    private val server: MinecraftServer,
) {
    suspend fun run(
        initialName: Component,
        color: BossEvent.BossBarColor,
        interval: Duration,
        onCreated: (ServerBossEvent) -> Unit = {},
        onClosed: (ServerBossEvent) -> Unit = {},
        update: (ServerBossEvent) -> Boolean,
    ) {
        val boss = ServerBossEvent(initialName, color, BossEvent.BossBarOverlay.PROGRESS)
        val attachedPlayers = mutableMapOf<UUID, net.minecraft.server.level.ServerPlayer>()
        boss.isVisible = true
        onCreated(boss)
        try {
            while (true) {
                synchronizePlayers(boss, attachedPlayers)
                if (!update(boss)) return
                delay(interval)
            }
        } finally {
            boss.isVisible = false
            attachedPlayers.values.forEach(boss::removePlayer)
            attachedPlayers.clear()
            onClosed(boss)
        }
    }
    private fun synchronizePlayers(
        boss: ServerBossEvent,
        attachedPlayers: MutableMap<UUID, net.minecraft.server.level.ServerPlayer>,
    ) {
        val currentPlayers = server.playerList.players.associateBy { it.uuid }
        attachedPlayers
            .filterKeys { it !in currentPlayers }
            .values
            .forEach(boss::removePlayer)
        currentPlayers
            .filterKeys { it !in attachedPlayers }
            .values
            .forEach(boss::addPlayer)
        attachedPlayers.clear()
        attachedPlayers.putAll(currentPlayers)
    }
}
