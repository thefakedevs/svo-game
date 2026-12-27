package ru.lavafrai.svogame.runtime

import net.minecraft.server.level.ServerPlayer
import net.neoforged.bus.api.Event
import net.neoforged.neoforge.common.NeoForge
import java.util.UUID

/** Server-authoritative increment for a participant inside the live objective. */
class ZonePresenceEvent(val player: ServerPlayer, val matchId: String, val seconds: Int) : Event() {
    init {
        require(seconds > 0)
        require(matchId.isNotBlank())
    }
}

/**
 * One instance per match. The game mode calls inside() for eligible team members
 * after updating the objective each server tick. Gaps never earn credit.
 */
class ZonePresenceTracker(private val matchId: String) {
    init { require(matchId.isNotBlank()) }

    private class Time(var lastTick: Int? = null, var ticks: Int = 0)
    private val progress = mutableMapOf<UUID, Time>()

    fun inside(player: ServerPlayer) {
        check(player.server.isSameThread)
        if (!player.isAlive || player.isSpectator || player.isRemoved) return
        val now = player.server.tickCount
        val time = progress.getOrPut(player.uuid) { Time() }
        if (time.lastTick == now) return
        time.lastTick = now
        if (++time.ticks == 20) {
            time.ticks = 0
            NeoForge.EVENT_BUS.post(ZonePresenceEvent(player, matchId, 1))
        }
    }
}
