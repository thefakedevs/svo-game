package ru.lavafrai.svogame.gameMod.network.redis

import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest

sealed class RedisIncomingEvent {
    class WipeRequest(val request: PregameWipeRequest): RedisIncomingEvent()
    class PrepareGame(val request: PrepareGameRequest): RedisIncomingEvent()
    class AddPlayer(val request: AddPlayerRequest): RedisIncomingEvent()
}