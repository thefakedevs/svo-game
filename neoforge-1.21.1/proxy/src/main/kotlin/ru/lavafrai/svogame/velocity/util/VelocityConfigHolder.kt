package ru.lavafrai.svogame.velocity.util

import ru.lavafrai.svogame.shared.models.configs.SvoVelocityConfig

class VelocityConfigHolder(initial: SvoVelocityConfig) {
    @Volatile
    private var _config: SvoVelocityConfig = initial

    val config: SvoVelocityConfig
        get() = _config

    @Synchronized
    fun install(new: SvoVelocityConfig) {
        _config = new
    }
}
