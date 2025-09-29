package models.requests

import kotlinx.serialization.Serializable
import models.MapId
import models.PlayerId
import kotlin.uuid.Uuid

@Serializable
data class GameStartRequest(
    val gameId: Uuid,
    val map: MapId,
    val players: List<PlayerId>,
    val attackTeam: List<PlayerId>,
    val defenseTeam: List<PlayerId>,
    val spectatorTeam: List<PlayerId>,
)