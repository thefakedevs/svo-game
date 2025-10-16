package ru.lavafrai.svogame.gameMod.server

import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.data.GameServerState


class ServerGameListener(
    val controller: GameController,
) {
    @SubscribeEvent
    fun onPlayerRespawn(event: PlayerEvent.PlayerRespawnEvent) {
        val player = (event.entity as? ServerPlayer) ?: return
        if (controller.state !is GameServerState.InGame) return
        controller.teleportPlayerToSpawn(player)
    }

    @SubscribeEvent
    fun onPlayerJoined(event: PlayerEvent.PlayerLoggedInEvent) {
        val player = (event.entity as? ServerPlayer) ?: return
        if (controller.state !is GameServerState.InGame) return
        controller.preparePlayer(player)
        controller.teleportPlayerToSpawn(player)
    }
}