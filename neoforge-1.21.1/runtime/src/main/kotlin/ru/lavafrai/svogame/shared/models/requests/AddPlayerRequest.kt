package ru.lavafrai.svogame.shared.models.requests

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.SvoTeam

@Serializable
data class AddPlayerRequest(
    val player: PlayerId,
    val playerName: String,
    val team: SvoTeam,
    // Required for trigger. The match ID prevents a delayed command affecting a later round.
    val sideId: String? = null,
    val matchId: String? = null,
    val transfer: Boolean = false,
    val squadId: String? = null,
    val requestId: String? = null,
    val remove: Boolean = false,
)
