package ru.lavafrai.svogame.velocity

import com.velocitypowered.api.event.Subscribe
import net.william278.velocitab.api.PlayerAddedToTabEvent

class VelocitabIntegration(
    private val plugin: SvoVelocityPlugin
) {
    @Subscribe
    fun onPlayerAddedToTab(event: PlayerAddedToTabEvent) {
        val player = event.player().player
        plugin.teamManager.updatePlayerTabColor(player)
    }
}
