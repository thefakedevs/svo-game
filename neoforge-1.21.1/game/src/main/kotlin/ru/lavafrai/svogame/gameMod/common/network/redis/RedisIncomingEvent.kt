package ru.lavafrai.svogame.gameMod.common.network.redis

import ru.lavafrai.svogame.gameMod.common.network.EventServerCommand

@Deprecated("Use EventServerCommand. Redis is only a transport implementation.")
typealias RedisIncomingEvent = EventServerCommand
