package ru.lavafrai.svogame.shared.models.duel

import kotlinx.serialization.Serializable

@Serializable
data class DuelLeaderboardEntry(
    val rank: Int,
    val uuid: String,
    val name: String,
    val gamesPlayed: Int,
    val wins: Int,
    val losses: Int,
    val winRatePercent: Int,
)

@Serializable
data class DuelLeaderboardSnapshot(
    val title: String = "Duels — top by win rate",
    val entries: List<DuelLeaderboardEntry> = emptyList(),
)
