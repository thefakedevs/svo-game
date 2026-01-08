package ru.lavafrai.svogame.shared.models.requests

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.PlayerId
import java.util.UUID
import ru.lavafrai.svogame.shared.serializers.UuidSerializer

@Serializable
data class PrepareGameRequest(
    @Serializable(UuidSerializer::class) val gameId: UUID,
    val players: List<PlayerId>,
    val attackTeam: List<PlayerId>,
    val defenseTeam: List<PlayerId>,
    val spectatorTeam: List<PlayerId>,
)