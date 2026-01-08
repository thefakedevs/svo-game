package ru.lavafrai.svogame.shared.models.game.status

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.serializers.InstantSerializer
import kotlinx.datetime.Instant

@Serializable
data class OngoingGame(
    @Serializable(InstantSerializer::class) val startTime: Instant,
    @Serializable(InstantSerializer::class) val expectedPreparationsEnd: Instant,
    @Serializable(InstantSerializer::class) val expectedEnd: Instant,
    val players: List<PlayerId>,
    val attackTeam: List<PlayerId>,
    val defenseTeam: List<PlayerId>,
    val spectatorTeam: List<PlayerId>,
    val mapInfo: MapInfoResult.Success,
)