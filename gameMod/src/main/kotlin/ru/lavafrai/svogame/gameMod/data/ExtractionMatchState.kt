package ru.lavafrai.svogame.gameMod.data

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.gameMod.extraction.definition.ExtractionMapDefinition
import ru.lavafrai.svogame.shared.models.match.MatchRoster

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
