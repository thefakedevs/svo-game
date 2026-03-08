package ru.lavafrai.svogame.shared.models.requests

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.SvoTeam

@Serializable
data class AddPlayerRequest(
    val player: PlayerId,
    val playerName: String,
    val team: SvoTeam,
)
