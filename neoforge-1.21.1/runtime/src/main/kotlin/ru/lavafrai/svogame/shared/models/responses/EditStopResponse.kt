package ru.lavafrai.svogame.shared.models.responses

import kotlinx.serialization.Serializable

@Serializable
data class EditStopResponse(
    val success: Boolean,
    val message: String? = null,
    val requestId: String? = null,
)
