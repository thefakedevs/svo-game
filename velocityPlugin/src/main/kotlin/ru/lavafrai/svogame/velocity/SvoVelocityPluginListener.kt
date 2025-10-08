package ru.lavafrai.svogame.velocity

import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.player.PlayerChooseInitialServerEvent

class SvoVelocityPluginListener(
    val plugin: SvoVelocityPlugin,
) {
    @Subscribe
    fun playerChooseInitialServerEvent(event: PlayerChooseInitialServerEvent) {
        event.setInitialServer(plugin.selectPlayerInitialServer(event.player))
    }
}