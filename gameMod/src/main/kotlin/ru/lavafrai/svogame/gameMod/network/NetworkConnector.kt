package ru.lavafrai.svogame.gameMod.network

import kotlinx.coroutines.channels.Channel
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.network.redis.RedisIncomingEvent
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame

interface NetworkConnector {
    val events: Channel<RedisIncomingEvent>
    fun respondWipeCompleted()
    fun respondGamePrepared(success: Boolean, message: String?, ongoingGame: OngoingGame?)
    fun respondAddPlayer(success: Boolean, message: String?)
    fun respondGameFinished(wonTeam: SvoTeam?, ongoingGame: OngoingGame)
    fun clearState()
    fun storeState(state: GameServerState)
    fun loadStateOrNull(): GameServerState
}

