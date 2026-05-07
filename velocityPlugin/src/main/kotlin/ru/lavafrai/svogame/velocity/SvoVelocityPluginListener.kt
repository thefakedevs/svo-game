package ru.lavafrai.svogame.velocity

import com.velocitypowered.api.event.PostOrder
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.connection.DisconnectEvent
import com.velocitypowered.api.event.player.PlayerChooseInitialServerEvent
import com.velocitypowered.api.event.player.ServerConnectedEvent
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.velocity.backend.SquadMembershipCache
import ru.lavafrai.svogame.velocity.duel.DuelManager
import ru.lavafrai.svogame.velocity.returning.ReturnToLobbyService

class SvoVelocityPluginListener(
    val plugin: SvoVelocityPlugin,
) : KoinComponent {
    private val duelManager: DuelManager by inject()
    private val returnToLobbyService: ReturnToLobbyService by inject()
    private val squadMembershipCache: SquadMembershipCache by inject()

    @Subscribe(order = PostOrder.LAST)
    fun playerChooseInitialServerEvent(event: PlayerChooseInitialServerEvent) {
        event.setInitialServer(plugin.selectPlayerInitialServer(event.player))
    }

    @Subscribe
    fun onDisconnect(event: DisconnectEvent) {
        val uuid = event.player.uniqueId
        plugin.pluginScope.launch {
            duelManager.onDisconnectRemoveChallenges(uuid)
        }
        squadMembershipCache.remove(uuid)
        squadMembershipCache.refreshSoon()
    }

    @Subscribe
    fun onServerConnected(event: ServerConnectedEvent) {
        returnToLobbyService.onPlayerConnected(event.player)
        squadMembershipCache.refreshSoon()
    }
}
