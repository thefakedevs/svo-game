package ru.lavafrai.svogame.shared.models.requests

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.PlayerId
import java.util.UUID
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import ru.lavafrai.svogame.shared.serializers.UuidSerializer

@Serializable
data class PrepareGameRequest(
    @Serializable(UuidSerializer::class) val gameId: UUID,
    val modeId: GameModeId = GameModeIds.CTF,
    val players: List<PlayerId>,
    val attackTeam: List<PlayerId>,
    val defenseTeam: List<PlayerId>,
    val spectatorTeam: List<PlayerId>,
    val matchBootSpec: MatchBootSpec? = null,
)
