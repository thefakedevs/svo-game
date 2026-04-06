package ru.lavafrai.svogame.shared.models.duel

import kotlinx.serialization.Serializable

/**
 * Снимок ямки. [playerUuids] — порядок **по времени захода в ямку** (раньше вошёл — раньше в списке);
 * строки UUID для стабильного JSON в Redis.
 */
@Serializable
data class DuelPitSnapshot(
    val playerUuids: List<String> = emptyList(),
    val epochMillis: Long = System.currentTimeMillis(),
)
