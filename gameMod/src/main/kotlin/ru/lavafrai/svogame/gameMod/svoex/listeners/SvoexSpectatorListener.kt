package ru.lavafrai.svogame.gameMod.svoex.listeners

import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.entity.living.LivingDeathEvent
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.eventbus.api.EventPriority
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.spectator.SvoexSpectatorBridge
import ru.lavafrai.svogame.shared.models.match.GameModeIds

class SvoexSpectatorListener(
    private val controller: CtfGameAccess,
) {
    private var tickCounter = 0

    @SubscribeEvent
    fun onPlayerLogin(event: PlayerEvent.PlayerLoggedInEvent) {
        if (!isExtractionActive()) return
        val player = event.entity as? ServerPlayer ?: return
        SvoexSpectatorBridge.forceSpectator(player, forceOperators = true)
        reselectAllSpectators("player_login:${player.uuid}", except = player)
    }

    @SubscribeEvent
    fun onPlayerRespawn(event: PlayerEvent.PlayerRespawnEvent) {
        if (!isExtractionActive()) return
        val player = event.entity as? ServerPlayer ?: return
        SvoexSpectatorBridge.forceSpectator(player, forceOperators = true)
        reselectAllSpectators("player_respawn:${player.uuid}", except = player)
    }

    @SubscribeEvent
    fun onPlayerLogout(event: PlayerEvent.PlayerLoggedOutEvent) {
        if (!isExtractionActive()) return
        val player = event.entity as? ServerPlayer ?: return
        SvoexSpectatorBridge.clearPlayer(player.uuid)
        reselectAllSpectators("player_logout:${player.uuid}", except = player)
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    fun onObservedPlayerDeath(event: LivingDeathEvent) {
        if (!isExtractionActive()) return
        val deadPlayer = event.entity as? ServerPlayer ?: return
        controller.server.playerList.players.forEach { spectator ->
            SvoexSpectatorBridge.reselectAfterTargetDeath(spectator, deadPlayer.uuid)
        }
    }

    @SubscribeEvent
    fun onServerTick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        if (!isExtractionActive()) return
        tickCounter = (tickCounter + 1) % GUARD_INTERVAL_TICKS
        if (tickCounter != 0) return
        controller.server.playerList.players.forEach { player ->
            SvoexSpectatorBridge.guardNonOperatorSpectator(player)
        }
    }

    private fun reselectAllSpectators(reason: String, except: ServerPlayer? = null) {
        controller.server.playerList.players.forEach { spectator ->
            if (except != null && spectator.uuid == except.uuid) return@forEach
            SvoexSpectatorBridge.reselectSpectator(spectator, reason, forceOperators = false)
        }
    }

    private fun isExtractionActive(): Boolean {
        val current = controller.state as? GameServerState.InGame ?: return false
        return current.game.modeId == GameModeIds.EXTRACTION
    }

    companion object {
        private const val GUARD_INTERVAL_TICKS = 4
    }
}
