package ru.lavafrai.svogame.shared.models.game.status

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.serializers.InstantSerializer
import kotlinx.datetime.Instant
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import ru.lavafrai.svogame.shared.models.match.MatchResult
import ru.lavafrai.svogame.shared.serializers.UuidSerializer
import java.util.UUID

@Serializable
data class OngoingGame(
    @Serializable(UuidSerializer::class) val gameId: UUID,
    val modeId: GameModeId = GameModeIds.CTF,
    @Serializable(InstantSerializer::class) val startTime: Instant,
    @Serializable(InstantSerializer::class) val expectedPreparationsEnd: Instant,
    @Serializable(InstantSerializer::class) val expectedEnd: Instant,
    val players: List<PlayerId>,
    val attackTeam: List<PlayerId>,
    val defenseTeam: List<PlayerId>,
    val spectatorTeam: List<PlayerId>,
    val mapInfo: MapInfoResult.Success,
    val matchBootSpec: MatchBootSpec? = null,
    val result: MatchResult? = null,
)
