package ru.lavafrai.svogame.velocity.duel

import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.server.RegisteredServer
import org.slf4j.Logger
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import ru.lavafrai.svogame.shared.models.game.status.SvoGameStatus
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.returning.ReturnToLobbyService

class PlayerRoutingService(
    private val plugin: SvoVelocityPlugin,
    private val duelManager: DuelManager,
    private val configHolder: VelocityConfigHolder,
    private val returnToLobbyService: ReturnToLobbyService,
    private val logger: Logger,
) {
    /**
     * Куда отправить игрока при входе на прокси ([PlayerChooseInitialServerEvent]).
     *
     * Порядок важен: **сначала CTF** (игра идёт и игрок в списке матча на прокси), **потом дуэль**.
     * Иначе при включённых дуэлях возможны странные пересечения состояний (дуэль проверялась раньше игры).
     */
    fun resolveInitialServer(player: Player): RegisteredServer {
        val config = configHolder.config

        if (returnToLobbyService.hasPendingLobbyReturn(player.uniqueId)) {
            return plugin.lobbyServer
        }

        val status = plugin.getStatus()
        if (status is SvoGameStatus.InGame) {
            val ongoingGame = status.ongoingGame
            val playerInGame = ongoingGame.players.any { it.uuid == player.uniqueId }
            if (playerInGame) {
                return plugin.gameServer
            }
        }

        if (config.duel.enabled && duelManager.shouldRouteToDuel(player.uniqueId)) {
            val duel = plugin.server.getServer(config.duel.duelServerName).orElse(null)
            if (duel != null) {
                return duel
            }
            logger.warn("Duel server \"{}\" not found in Velocity — sending to lobby", config.duel.duelServerName)
        }

        return plugin.lobbyServer
    }
}
