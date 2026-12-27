package ru.lavafrai.svogame.gameMod.ctf.listeners

import ru.lavafrai.svogame.gameMod.ctf.content.CtfContent
import ru.lavafrai.svogame.gameMod.ctf.CtfWorldProtection
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.level.BlockEvent
import net.neoforged.bus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.ctf.model.ctfState
import ru.lavafrai.svogame.gameMod.ctf.model.*
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.util.toCoordinates
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess

/** Routes CTF NeoForge events to the shared match controller. */
class CtfServerGameListener(
    val controller: CtfGameAccess,
){

    @SubscribeEvent
    fun onPlayerJoined(event: PlayerEvent.PlayerLoggedInEvent) {
        if (!controller.isCtfActive()) return
        val player = (event.entity as? ServerPlayer) ?: return

        if (controller.state !is GameServerState.InGame) return
        controller.preparePlayer(player)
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
        if (!CtfWorldProtection.canPlaceStand(st, coords)) {
            event.isCanceled = true
            player.sendSystemMessage(Component.literal("Поставьте флаг в зоне, доступной обеим командам."))
            return
        }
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
