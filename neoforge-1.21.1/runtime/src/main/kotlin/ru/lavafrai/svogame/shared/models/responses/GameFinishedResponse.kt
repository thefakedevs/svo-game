package ru.lavafrai.svogame.shared.models.responses

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame


@Serializable
data class GameFinishedResponse(
    val winner: SvoTeam?,
    val game: OngoingGame,
    val returnAfterMs: Long = 0,
)
