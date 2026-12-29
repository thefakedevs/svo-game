package ru.lavafrai.svogame.velocity.connector

import kotlinx.coroutines.channels.Channel
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.EventServerPurpose
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse


interface GameServerConnector {
    val eventChannel: Channel<GameServerEvent>
    suspend fun pregameWipe(
        modeId: GameModeId,
        map: String,
        matchBootSpec: MatchBootSpec? = null,
        purpose: EventServerPurpose = EventServerPurpose.MATCH,
    ): Result<Unit>
    suspend fun edit(request: ru.lavafrai.svogame.shared.models.requests.EditStopRequest): Result<String>
    suspend fun prepareGame(
        modeId: GameModeId,
        attackPlayers: List<PlayerId>,
        defensePlayers: List<PlayerId>,
        spectatorPlayers: List<PlayerId>,
        matchBootSpec: MatchBootSpec? = null,
    ): Result<OngoingGame>
    suspend fun control(matchId: java.util.UUID, action: String, winner: String? = null): Result<Unit>
    suspend fun changePlayer(request: ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest): Result<Unit>

}

sealed class GameServerEvent {
    data class RosterChanged(val matchId: String): GameServerEvent()
    data class GameFinished(val event: GameFinishedResponse): GameServerEvent()
}
