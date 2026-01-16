package ru.lavafrai.svogame.shared.models.requests

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.MapId

@Serializable
data class PregameWipeRequest(
    val map: MapId,
)