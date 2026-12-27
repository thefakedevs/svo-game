package ru.lavafrai.svogame.shared.models.responses

import kotlinx.serialization.Serializable

@Serializable
data class AddPlayerResponse(
    val success: Boolean,
    val message: String? = null,
)
