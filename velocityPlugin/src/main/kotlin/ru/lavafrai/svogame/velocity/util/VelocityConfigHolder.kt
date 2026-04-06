package ru.lavafrai.svogame.velocity.util

import ru.lavafrai.svogame.shared.models.configs.SvoVelocityConfig

class VelocityConfigHolder(initial: SvoVelocityConfig) {
    @Volatile
    private var _config: SvoVelocityConfig = initial

    val config: SvoVelocityConfig
        get() = _config

    @Synchronized
    fun reload(): SvoVelocityConfig {
        val new = tryToLoadConfig()
        _config = new
        return new
    }
}
