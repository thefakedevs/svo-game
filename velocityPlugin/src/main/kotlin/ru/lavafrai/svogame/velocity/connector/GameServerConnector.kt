package ru.lavafrai.svogame.velocity.connector

import kotlinx.coroutines.channels.Channel
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse


interface GameServerConnector {
    val eventChannel: Channel<GameServerEvent>
    suspend fun pregameWipe(map: String): Result<Unit>
    suspend fun prepareGame(
        attackPlayers: List<PlayerId>,
        defensePlayers: List<PlayerId>,
        spectatorPlayers: List<PlayerId>,
    ): Result<OngoingGame>
    suspend fun addPlayer(player: PlayerId, playerName: String, team: ru.lavafrai.svogame.shared.models.SvoTeam): Result<Unit>
}

sealed class GameServerEvent {
    data class GameFinished(val event: GameFinishedResponse): GameServerEvent()
}