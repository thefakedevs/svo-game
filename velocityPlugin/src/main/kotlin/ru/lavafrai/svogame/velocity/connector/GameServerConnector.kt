package ru.lavafrai.svogame.velocity.connector

import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame


interface GameServerConnector {
    suspend fun pregameWipe(map: String): Result<Unit>
    suspend fun prepareGame(
        attackPlayers: List<PlayerId>,
        defensePlayers: List<PlayerId>,
        spectatorPlayers: List<PlayerId>,
    ): Result<OngoingGame>
}