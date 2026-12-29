package ru.lavafrai.svogame.shared.models.requests

import kotlinx.serialization.Serializable

@Serializable
data class EditStopRequest(
    val reason: String = "proxy_request",
    val action: String = "stop",
    val requestId: String? = null,
    val sessionId: String? = null,
    val map: String? = null,
    val target: String? = null,
    val archivePath: String? = null,
    val affected: List<String> = emptyList(),
)
