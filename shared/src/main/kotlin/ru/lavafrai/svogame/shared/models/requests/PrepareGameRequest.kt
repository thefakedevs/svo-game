package ru.lavafrai.svogame.shared.models.requests

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.PlayerId
import kotlin.uuid.Uuid

@Serializable
data class PrepareGameRequest(
    val gameId: Uuid,
    val players: List<PlayerId>,
    val attackTeam: List<PlayerId>,
    val defenseTeam: List<PlayerId>,
    val spectatorTeam: List<PlayerId>,
)