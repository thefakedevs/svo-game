package ru.lavafrai.svogame.gameMod.svoex.runtime

import net.minecraft.server.level.ServerPlayer

interface SvoexSpectatorPacketGuard {
    fun shouldCancelExtractionSpectatorInteraction(player: ServerPlayer): Boolean
    fun shouldCancelExtractionSpectatorTeleport(player: ServerPlayer): Boolean
}

object SvoexSpectatorPacketAccess {
    @Volatile
    private var current: SvoexSpectatorPacketGuard? = null

    fun install(guard: SvoexSpectatorPacketGuard) {
        current = guard
    }

    fun clear(guard: SvoexSpectatorPacketGuard) {
        if (current === guard) {
            current = null
        }
    }

    fun currentOrNull(): SvoexSpectatorPacketGuard? = current
}
