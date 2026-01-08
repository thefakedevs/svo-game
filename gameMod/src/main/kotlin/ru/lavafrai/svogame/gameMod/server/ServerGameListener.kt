package ru.lavafrai.svogame.gameMod.server

import net.minecraft.server.level.ServerPlayer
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
import net.minecraft.network.chat.Component
import net.minecraft.ChatFormatting


class ServerGameListener(
    val controller: GameController,
): KoinComponent {
    private val config by inject<ServerConfig>()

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

    @SubscribeEvent
    fun onBlockPlaced(event: BlockEvent.EntityPlaceEvent) {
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
        val player = event.player as? ServerPlayer ?: return
        val st = controller.state as? GameServerState.InGame ?: return
        if (st.phase != GamePhase.Preparation) return
        val team = controller.teams.getPlayerTeam(player) ?: return
        if (team != SvoTeam.Defense) return

        val brokenBlock = event.state.block
        val isFlagStand = brokenBlock == SvoGameMod.Companion.Blocks.FLAG_STAND.get()
        if (!isFlagStand) return

        // Если ломают текущий стенд — обнуляем координату
        val level = player.serverLevel()
        val coords = toCoordinates(level, event.pos)
        if (st.defenseFlagStand == null) return
        if (st.defenseFlagStand == coords) {
            controller.updateDefenseFlagStand(null)
        }
    }
}