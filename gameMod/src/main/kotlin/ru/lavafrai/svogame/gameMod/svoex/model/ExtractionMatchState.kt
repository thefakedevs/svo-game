package ru.lavafrai.svogame.gameMod.svoex.model

import kotlinx.datetime.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.MatchState
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.serializers.InstantSerializer
import ru.lavafrai.svogame.shared.serializers.UuidSerializer
import java.util.UUID

enum class ExtractionPhase {
    ACTIVE,
    ESCALATION,
    EVACUATION,
}

@Serializable
data class ExtractionZoneRef(
    val dimension: String,
    val x: Int,
    val y: Int,
    val z: Int,
) {
    val key: String get() = "$dimension:$x:$y:$z"
}

@Serializable
data class ExtractionMatchState(
    val schemaVersion: Int = 3,
    val phase: ExtractionPhase = ExtractionPhase.ACTIVE,
    @Serializable(InstantSerializer::class) val phaseStartedAt: Instant? = null,
    @Serializable(InstantSerializer::class) val phaseEndsAt: Instant? = null,
    val selectedEvacuationZones: List<ExtractionZoneRef> = emptyList(),
    val evacuatedPlayers: List<@Serializable(UuidSerializer::class) UUID> = emptyList(),
)

object ExtractionMatchStateCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun read(match: MatchState): ExtractionMatchState? =
        match.takeIf { it.modeId == GameModeIds.EXTRACTION }
            ?.let { json.decodeFromJsonElement<ExtractionMatchState>(it.payload) }

    fun write(match: MatchState, state: ExtractionMatchState): MatchState =
        match.copy(payload = json.encodeToJsonElement(state).jsonObject)
}

val GameServerState.InGame.extractionState: ExtractionMatchState?
    get() = ExtractionMatchStateCodec.read(match)

fun GameServerState.InGame.withExtractionState(state: ExtractionMatchState): GameServerState.InGame =
    copy(match = ExtractionMatchStateCodec.write(match, state))
