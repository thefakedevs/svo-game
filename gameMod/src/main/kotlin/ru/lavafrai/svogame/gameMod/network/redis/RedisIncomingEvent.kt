package ru.lavafrai.svogame.gameMod.network.redis

import ru.lavafrai.svogame.gameMod.network.EventServerCommand

@Deprecated("Use EventServerCommand. Redis is only a transport implementation.")
typealias RedisIncomingEvent = EventServerCommand
