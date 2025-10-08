package ru.lavafrai.svogame.shared.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LockFile(
    @SerialName("map_to_load") val mapToLoad: MapId? = null,
    @SerialName("wipe") val wipe: Boolean = false,
) {
    companion object {
        const val FILE_NAME = "svo.json.lock"
    }
}
