package ru.lavafrai.svogame.shared.models.match

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.serializers.UuidSerializer
import java.util.UUID

@Serializable
data class MatchSide(
    val id: String,
    val displayName: String = id,
    val players: List<PlayerId> = emptyList(),
    val squadId: String? = null,
    /** A side can own several complete squads, plus unaffiliated players. */
    val squads: Map<String, List<PlayerId>> = emptyMap(),
)

@Serializable
data class MatchRoster(
    val sides: List<MatchSide> = emptyList(),
    val spectators: List<PlayerId> = emptyList(),
)

@Serializable
data class MatchBootSpec(
    @Serializable(UuidSerializer::class) val matchId: UUID,
    val modeId: GameModeId,
    val mapId: MapId,
    val roster: MatchRoster = MatchRoster(),
    val modePayload: JsonObject = JsonObject(emptyMap()),
)
