package ru.lavafrai.svogame.gameMod.common.moderate

import net.minecraft.server.level.ServerPlayer
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.neoforge.event.entity.player.PlayerEvent

class ModeratorListener {
    @SubscribeEvent
    fun onPlayerLogout(event: PlayerEvent.PlayerLoggedOutEvent) {
        (event.entity as? ServerPlayer)?.let(ModeratorManager::onPlayerDisconnect)
    }

    @SubscribeEvent
    fun onRespawn(event: PlayerEvent.PlayerRespawnEvent) = refresh(event)

    @SubscribeEvent
    fun onDimensionChange(event: PlayerEvent.PlayerChangedDimensionEvent) = refresh(event)

    private fun refresh(event: PlayerEvent) {
        val player = event.entity as? ServerPlayer ?: return
        if (ModeratorManager.isModerating(player)) ModeratorManager.sync(player)
    }
}
