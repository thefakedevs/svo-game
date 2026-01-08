package ru.lavafrai.svogame.gameMod.data

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import kotlinx.datetime.Instant
import ru.lavafrai.svogame.shared.serializers.InstantSerializer

@Serializable
sealed class GameServerState {
    object Idle: GameServerState()
    @Serializable data class AwaitingWipe(val map: MapId): GameServerState()
    @Serializable data class InGame(
        val game: OngoingGame,
        val phase: GamePhase = GamePhase.Preparation,
        val defenseFlagStand: Coordinates? = null,
        @Serializable(InstantSerializer::class) val overtimeStartTime: Instant? = null,
        @Serializable(InstantSerializer::class) val flagDroppedTime: Instant? = null,
    ): GameServerState()
}