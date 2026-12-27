package ru.lavafrai.svogame.shared.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.EventServerPurpose
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec

@Serializable
data class LockFile(
    @SerialName("map_to_load") val mapToLoad: MapId? = null,
    @SerialName("wipe") val wipe: Boolean = false,
    @SerialName("mode_id") val modeId: GameModeId? = GameModeIds.CTF,
    @SerialName("match_boot_spec") val matchBootSpec: MatchBootSpec? = null,
    @SerialName("purpose") val purpose: EventServerPurpose = EventServerPurpose.MATCH,
) {
    companion object {
        const val FILE_NAME = "svo.json.lock"
    }
}
