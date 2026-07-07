package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.event.server.ServerStoppedEvent
import net.minecraftforge.eventbus.api.SubscribeEvent

object CommonMapMarkerListener {
    private var tickCounter = 0

    @SubscribeEvent
    fun onPlayerLogout(event: PlayerEvent.PlayerLoggedOutEvent) {
        val player = event.entity as? ServerPlayer ?: return
        CommonMapServerState.clearPlayer(player)
        PlayerMapMarkerRegistry.clearPlayer(player.server, player.uuid)
    }

    @SubscribeEvent
    fun onServerTick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        tickCounter = (tickCounter + 1) % GUARD_INTERVAL_TICKS
        if (tickCounter != 0) return
        CommonMapServerState.refreshMarkersForAll(event.server)
    }

    @SubscribeEvent
    fun onServerStopped(event: ServerStoppedEvent) {
        CommonMapServerState.clearAll()
        PlayerMapMarkerRegistry.clearAll()
        tickCounter = 0
    }

    private const val GUARD_INTERVAL_TICKS = 100
}
