package ru.lavafrai.svogame.shared.models.responses

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame

@Serializable
data class PrepareGameResponse(
    val success: Boolean,
    val message: String? = null,
    val game: OngoingGame? = null,
)