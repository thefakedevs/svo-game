package ru.lavafrai.svogame.shared.models.requests

import kotlinx.serialization.Serializable

@Serializable
data class CancelTriggerRequest(val matchId: String, val requestId: String)

@Serializable
data class CancelTriggerResponse(val success: Boolean, val message: String? = null)
