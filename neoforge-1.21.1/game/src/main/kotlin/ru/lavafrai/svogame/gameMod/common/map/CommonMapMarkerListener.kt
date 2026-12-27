package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.server.level.ServerPlayer
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.server.ServerStoppingEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent

object CommonMapMarkerListener {
    @SubscribeEvent
    fun onPlayerLogout(event: PlayerEvent.PlayerLoggedOutEvent) {
        (event.entity as? ServerPlayer)?.let(CommonMapServerState::clearPlayer)
    }

    @SubscribeEvent
    fun onRespawn(event: PlayerEvent.PlayerRespawnEvent) {
        (event.entity as? ServerPlayer)?.let(CommonMapServerState::clearPlayer)
    }

    @SubscribeEvent
    fun onDimensionChange(event: PlayerEvent.PlayerChangedDimensionEvent) {
        (event.entity as? ServerPlayer)?.let(CommonMapServerState::clearPlayer)
    }

    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.LOW)
    fun onServerTick(event: ServerTickEvent.Post) {
        CommonMapRenderer.tick(event.server)
        CommonMapServerState.tick(event.server)
    }

    @SubscribeEvent
    fun onServerStopping(event: ServerStoppingEvent) {
        MapTeleportServer.clear()
        CommonMapRenderer.cancel(event.server)
    }

    @SubscribeEvent
    fun onServerStopped(event: ServerStoppedEvent) {
        CommonMapZone.clearAll()
        CommonMapServerState.clearAll()
    }
}

