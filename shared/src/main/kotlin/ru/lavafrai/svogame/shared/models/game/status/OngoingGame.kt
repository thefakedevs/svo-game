package ru.lavafrai.svogame.shared.models.game.status

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.serializers.InstantSerializer
import kotlin.time.Instant

@Serializable
data class OngoingGame(
    @Serializable(InstantSerializer::class) val startTime: Instant,
    val players: List<PlayerId>,
    val attackTeam: PlayerId,
    val defenceTeam: PlayerId,
    val spectatorTeam: PlayerId,
)