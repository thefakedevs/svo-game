package ru.lavafrai.svogame.velocity.spatia

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * События Spatia Control (GET /events), см. документацию Spatia:
 *
 * - `session.prepared` — арена готова; payload: sessionId, arenaId, externalSessionId, presetId, mapId,
 *   createdAtMs, preparationDurationMs, hardTimeoutAtMs (+ technicalProfile, metadata при необходимости).
 * - `session.finished` — арена уничтожена (external control); payload: sessionId, arenaId, externalSessionId,
 *   presetId, mapId, createdAtMs, finishedAtMs, reason, result (+ technicalProfile, metadata).
 *
 * `reason` у `session.finished`: `timeout`, `cancelled`, `error`, `victory.player`, `victory.team`.
 */
object SpatiaEventTypes {
    const val SESSION_PREPARED = "session.prepared"
    const val SESSION_FINISHED = "session.finished"
}

object SpatiaSessionFinishReasons {
    const val TIMEOUT = "timeout"
    const val CANCELLED = "cancelled"
    const val ERROR = "error"
    const val VICTORY_PLAYER = "victory.player"
    const val VICTORY_TEAM = "victory.team"
}

@Serializable
data class CreateSessionRequest(
    val externalSessionId: String? = null,
    val presetId: String,
    val mapId: String? = null,
    val players: List<CreateSessionPlayer>,
)

@Serializable
data class CreateSessionPlayer(
    val playerId: String,
    val teamId: String? = null,
)

@Serializable
data class SessionPreparedPayload(
    val sessionId: String,
    val arenaId: String,
    val externalSessionId: String? = null,
    val presetId: String = "",
    val mapId: String = "",
    val createdAtMs: Long = 0,
    val preparationDurationMs: Long = 0,
    val hardTimeoutAtMs: Long = 0,
    val technicalProfile: JsonObject? = null,
    val metadata: JsonObject? = null,
)

@Serializable
data class PollEventsResponse(
    val events: List<ControlEventEnvelope> = emptyList(),
    val nextAfterEventId: Long = 0,
)

@Serializable
data class ControlEventEnvelope(
    val eventId: Long,
    val eventType: String,
    val createdAtMs: Long,
    val payload: kotlinx.serialization.json.JsonElement,
)

@Serializable
data class SessionFinishedPayload(
    val sessionId: String,
    val arenaId: String,
    val externalSessionId: String? = null,
    val presetId: String = "",
    val mapId: String = "",
    val createdAtMs: Long = 0,
    val finishedAtMs: Long = 0,
    val reason: String = "",
    /** Для `reason=error` и т.п. может отсутствовать или быть пустым. */
    val result: ArenaGameReport? = null,
    val technicalProfile: JsonObject? = null,
    val metadata: JsonObject? = null,
)

@Serializable
data class ArenaGameReport(
    val outcome: String = "",
    val winners: List<ArenaGameWinner> = emptyList(),
    val participants: List<ArenaGameParticipantResult> = emptyList(),
    val teams: List<ArenaGameTeamResult> = emptyList(),
    val returnPlayers: List<String> = emptyList(),
    val statistics: JsonObject? = null,
    val metadata: JsonObject? = null,
)

@Serializable
data class ArenaGameWinner(
    val kind: String,
    val id: String,
)

@Serializable
data class ArenaGameParticipantResult(
    val playerId: String,
    val teamId: String? = null,
    val won: Boolean = false,
)

@Serializable
data class ArenaGameTeamResult(
    val teamId: String = "",
    val won: Boolean = false,
)

@Serializable
data class ErrorResponse(
    val code: String = "",
    val message: String = "",
)
