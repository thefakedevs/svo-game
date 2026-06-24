package ru.lavafrai.svogame.gameMod.common.network

import kotlinx.coroutines.channels.Channel
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.EventServerCapabilities

interface NetworkConnector {
    val events: Channel<EventServerCommand>
    fun publishCapabilities(capabilities: EventServerCapabilities)
    fun respondWipe(success: Boolean, message: String?)
    fun respondWipeCompleted()
    fun respondGamePrepared(success: Boolean, message: String?, ongoingGame: OngoingGame?)
    fun respondAddPlayer(success: Boolean, message: String?)
    fun respondEditStopped(success: Boolean, message: String?)
    fun respondGameFinished(wonTeam: SvoTeam?, ongoingGame: OngoingGame)
    fun clearState()
    fun storeState(state: GameServerState)
    fun loadStateOrNull(): GameServerState
}

