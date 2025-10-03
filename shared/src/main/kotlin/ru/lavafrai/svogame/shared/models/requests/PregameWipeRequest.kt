package ru.lavafrai.svogame.shared.models.requests

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.MapId
import kotlin.uuid.Uuid

@Serializable
data class PregameWipeRequest(
    val map: MapId,
)