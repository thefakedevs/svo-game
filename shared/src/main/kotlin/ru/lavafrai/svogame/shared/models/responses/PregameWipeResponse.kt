package ru.lavafrai.svogame.shared.models.responses

import kotlinx.serialization.Serializable

@Serializable
data class PregameWipeResponse(
    val success: Boolean,
    val message: String? = null,
)