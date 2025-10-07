package ru.lavafrai.svogame.gameMod.network.redis

import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest

sealed class RedisIncomingEvent {
    class WipeRequest(val event: PregameWipeRequest): RedisIncomingEvent()
}