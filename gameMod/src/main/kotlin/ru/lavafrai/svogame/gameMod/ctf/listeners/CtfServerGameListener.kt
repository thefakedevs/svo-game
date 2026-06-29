package ru.lavafrai.svogame.gameMod.ctf.listeners

import ru.lavafrai.svogame.gameMod.ctf.content.CtfContent
import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.event.level.BlockEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.ctf.model.ctfState
import ru.lavafrai.svogame.gameMod.ctf.model.*
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.util.toCoordinates
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess

/** Routes CTF Forge events to the shared match controller. */
class CtfServerGameListener(
    val controller: CtfGameAccess,
){

    @SubscribeEvent
    fun onPlayerRespawn(event: PlayerEvent.PlayerRespawnEvent) {
        if (!controller.isCtfActive()) return
        val player = (event.entity as? ServerPlayer) ?: return
        if (controller.state !is GameServerState.InGame) return
        controller.teleportPlayerToSpawn(player)
    }

    @SubscribeEvent
    fun onPlayerJoined(event: PlayerEvent.PlayerLoggedInEvent) {
        if (!controller.isCtfActive()) return
        val player = (event.entity as? ServerPlayer) ?: return

        if (controller.state !is GameServerState.InGame) return
        controller.preparePlayer(player)
        controller.teleportPlayerToSpawn(player)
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
        val isFlagStand = placedBlock == CtfContent.FLAG_STAND.get()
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
        val isFlagStand = brokenBlock == CtfContent.FLAG_STAND.get()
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
