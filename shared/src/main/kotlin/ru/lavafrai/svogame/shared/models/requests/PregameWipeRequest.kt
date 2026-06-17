package ru.lavafrai.svogame.shared.models.requests

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.EventServerPurpose
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec

@Serializable
data class PregameWipeRequest(
    val map: MapId,
    val modeId: GameModeId = GameModeIds.CTF,
    val matchBootSpec: MatchBootSpec? = null,
    val purpose: EventServerPurpose = EventServerPurpose.MATCH,
)
