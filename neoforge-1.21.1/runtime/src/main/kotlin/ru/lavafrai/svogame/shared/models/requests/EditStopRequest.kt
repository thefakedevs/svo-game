package ru.lavafrai.svogame.shared.models.requests

import kotlinx.serialization.Serializable

@Serializable
data class EditStopRequest(
    val reason: String = "proxy_request",
)
