package ru.lavafrai.svogame.velosityPlugin;

import com.google.inject.Inject
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent
import com.velocitypowered.api.plugin.Plugin
import org.slf4j.Logger

@Plugin(
    id = "svo-velocity-plugin",
    name = "svo-velocity-plugin",
    version = BuildConstants.VERSION
)
class SvoVelocityPlugin @Inject constructor(val logger: Logger) {

    @Subscribe
    fun onProxyInitialization(event: ProxyInitializeEvent) {
    }
}
