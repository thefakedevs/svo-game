package ru.lavafrai.svogame.gameMod.svoex.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionMapDefinition
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.MatchState
import ru.lavafrai.svogame.shared.models.match.MatchRoster
import ru.lavafrai.svogame.shared.models.match.GameModeIds

@Serializable
enum class ExtractionPhase {
    WARMUP,
    ACTIVE,
    ESCALATION,
    EVACUATION,
    FINISHED,
}

@Serializable
enum class ExtractionPlayerStatus {
    ALIVE,
    DOWN,
    OFFLINE,
    CONFIRMED,
}

@Serializable
enum class ExtractionDeathCardStatus {
    DROPPED,
    CARRIED,
    REVIVED,
    CONFIRMED,
}

@Serializable
data class ExtractionDeathCardState(
    val deathId: String,
    val ownerPlayerUuid: String? = null,
    val ownerSquadId: String? = null,
    val kind: String = "player",
    val scoreValue: Int = 1,
    val reviveable: Boolean = true,
    val status: ExtractionDeathCardStatus = ExtractionDeathCardStatus.DROPPED,
    val carrierUuid: String? = null,
)

@Serializable
data class ExtractionMatchState(
    val phase: ExtractionPhase = ExtractionPhase.WARMUP,
    val phaseEndsAtEpochMillis: Long = 0L,
    val roster: MatchRoster = MatchRoster(),
    val playerTeamCache: Map<String, String> = emptyMap(),
    val mapDefinition: ExtractionMapDefinition? = null,
    val matchSeed: Long = 0L,
    val playerStatuses: Map<String, ExtractionPlayerStatus> = emptyMap(),
    val issuedStartKits: Set<String> = emptySet(),
    val score: Map<String, Int> = emptyMap(),
    val squadKnowledge: Map<String, Set<String>> = emptyMap(),
    val deathCards: Map<String, ExtractionDeathCardState> = emptyMap(),
    val expectedExtractionZones: List<String> = emptyList(),
    val activeExtractionZones: List<String> = emptyList(),
    val evacuatedPlayers: Set<String> = emptySet(),
)

/** Serializes SVOEX state without making shared lifecycle code depend on it. */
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
