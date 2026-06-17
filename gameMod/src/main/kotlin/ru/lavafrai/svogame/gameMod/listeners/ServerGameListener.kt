package ru.lavafrai.svogame.gameMod.listeners

import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.event.entity.living.LivingDeathEvent
import net.minecraftforge.event.entity.player.EntityItemPickupEvent
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.event.level.BlockEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.SvoGameMod
import ru.lavafrai.svogame.gameMod.data.GamePhase
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.util.toCoordinates
import ru.lavafrai.svogame.shared.models.SvoTeam
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import ru.lavafrai.svogame.gameMod.server.GameController


class ServerGameListener(
    val controller: GameController,
): KoinComponent {
    private val config by inject<ServerConfig>()

    @SubscribeEvent
    fun onPlayerRespawn(event: PlayerEvent.PlayerRespawnEvent) {
        if (!controller.isCtfActive() && !controller.isExtractionActive()) return
        val player = (event.entity as? ServerPlayer) ?: return
        if (controller.state !is GameServerState.InGame) return
        if (controller.isExtractionActive()) {
            controller.preparePlayer(player)
            if (controller.shouldTeleportPlayerToSpawn(player)) {
                controller.teleportPlayerToSpawn(player)
            }
            return
        }
        controller.teleportPlayerToSpawn(player)
    }

    @SubscribeEvent
    fun onPlayerJoined(event: PlayerEvent.PlayerLoggedInEvent) {
        if (!controller.isCtfActive() && !controller.isExtractionActive()) return
        val player = (event.entity as? ServerPlayer) ?: return

        if (controller.state !is GameServerState.InGame) return
        if (controller.isExtractionActive()) {
            controller.handleExtractionPlayerJoin(player)
        }
        controller.preparePlayer(player)
        if (controller.isExtractionActive() && !controller.shouldTeleportPlayerToSpawn(player)) {
            return
        }
        controller.teleportPlayerToSpawn(player)
    }

    @SubscribeEvent
    fun onPlayerLogout(event: PlayerEvent.PlayerLoggedOutEvent) {
        if (!controller.isExtractionActive()) return
        val player = (event.entity as? ServerPlayer) ?: return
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
        }
    }

    @SubscribeEvent
    fun onBlockPlaced(event: BlockEvent.EntityPlaceEvent) {
        if (!controller.isCtfActive()) return
        val player = event.entity as? ServerPlayer ?: return
        val st = controller.state as? GameServerState.InGame ?: return
        if (st.phase != GamePhase.Preparation) return
        val team = controller.teams.getPlayerTeam(player) ?: return
        if (team != SvoTeam.Defense) return

        val placedBlock = event.placedBlock.block
        val isFlagStand = placedBlock == SvoGameMod.Companion.Blocks.FLAG_STAND.get()
        if (!isFlagStand) return

        val level = player.serverLevel()
        val coords = toCoordinates(level, event.pos)
        controller.updateDefenseFlagStand(coords)
    }

    @SubscribeEvent
    fun onBlockBroken(event: BlockEvent.BreakEvent) {
        if (!controller.isCtfActive()) return
        val player = event.player as? ServerPlayer ?: return
        val st = controller.state as? GameServerState.InGame ?: return

        val brokenBlock = event.state.block
        val isFlagStand = brokenBlock == SvoGameMod.Companion.Blocks.FLAG_STAND.get()
        if (!isFlagStand) return

        if (st.phase != GamePhase.Preparation) {
            event.isCanceled = true
            return
        }

        val team = controller.teams.getPlayerTeam(player) ?: return
        if (team != SvoTeam.Defense) return

        // Если ломают текущий стенд — обнуляем координату
        val level = player.serverLevel()
        val coords = toCoordinates(level, event.pos)
        if (st.defenseFlagStand == null) return
        if (st.defenseFlagStand == coords) {
            controller.updateDefenseFlagStand(null)
        }
    }
}
