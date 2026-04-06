package ru.lavafrai.svogame.shared.models.duel

import kotlinx.serialization.Serializable

@Serializable
data class DuelMatchResult(
    val matchId: String,
    val winner: String,
    val loser: String,
)
