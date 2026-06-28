package ru.lavafrai.svogame.gameMod.svoex.listeners

import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.event.entity.living.LivingDeathEvent
import net.minecraftforge.event.entity.player.EntityItemPickupEvent
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.svoex.api.SvoexGameAccess
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState

/** Routes SVOEX Forge events to the shared match controller. */
class SvoexServerGameListener(
    private val controller: SvoexGameAccess,
) {
    @SubscribeEvent
    fun onPlayerRespawn(event: PlayerEvent.PlayerRespawnEvent) {
        if (!controller.isExtractionActive()) return
        val player = event.entity as? ServerPlayer ?: return
        if (controller.state !is GameServerState.InGame) return

        controller.preparePlayer(player)
        if (controller.shouldTeleportPlayerToSpawn(player)) {
            controller.teleportPlayerToSpawn(player)
        }
    }

    @SubscribeEvent
    fun onPlayerJoined(event: PlayerEvent.PlayerLoggedInEvent) {
        if (!controller.isExtractionActive()) return
        val player = event.entity as? ServerPlayer ?: return
        if (controller.state !is GameServerState.InGame) return

        controller.handleExtractionPlayerJoin(player)
        controller.preparePlayer(player)
        if (controller.shouldTeleportPlayerToSpawn(player)) {
            controller.teleportPlayerToSpawn(player)
        }
    }

    @SubscribeEvent
    fun onPlayerLogout(event: PlayerEvent.PlayerLoggedOutEvent) {
        if (!controller.isExtractionActive()) return
        val player = event.entity as? ServerPlayer ?: return
        if (controller.state !is GameServerState.InGame) return
        controller.handleExtractionPlayerLogout(player)
    }

    @SubscribeEvent
    fun onLivingDeath(event: LivingDeathEvent) {
        if (!controller.isExtractionActive()) return
        val player = event.entity as? ServerPlayer ?: return
        if (controller.state !is GameServerState.InGame) return
        controller.handleExtractionPlayerDeath(player)
    }

    @SubscribeEvent
    fun onItemPickup(event: EntityItemPickupEvent) {
        if (!controller.isExtractionActive()) return
        val player = event.entity as? ServerPlayer ?: return
        if (controller.state !is GameServerState.InGame) return
        if (!controller.handleExtractionDogTagPickup(player, event.item.item)) {
            event.isCanceled = true
            if (event.item.item.isEmpty) {
                event.item.discard()
            }
        }
    }
}
