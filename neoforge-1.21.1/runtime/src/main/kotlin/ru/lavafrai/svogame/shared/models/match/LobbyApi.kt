package ru.lavafrai.svogame.shared.models.match

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** Protocol between the trusted lobby service and Velocity. Never trust a client-supplied UUID. */
@Serializable
enum class ServerPhase { LOBBY, VOTING, DRAFT, STARTING, IN_GAME, FINISHING, EDITING }

@Serializable
enum class LobbyAction { STATUS, READY, VOTE, JOIN }

@Serializable
data class LobbyRequest(
    val requestId: String,
    val playerId: String,
    val action: LobbyAction,
    val issuedAtMs: Long,
    val ready: Boolean? = null,
    val votingId: String? = null,
    val preset: String? = null,
    val matchId: String? = null,
    /** Optional preference from joinableTeams. An omitted team requests automatic assignment. */
    val team: String? = null,
)

@Serializable
data class VoteOption(val id: String, val name: String, val mode: String, val map: String, val teams: Int,
                      val rules: JsonObject = JsonObject(emptyMap()))

@Serializable
data class LobbyState(
    val phase: ServerPhase,
    val publicGamesEnabled: Boolean,
    val readyCount: Int,
    val minimum: Int,
    val ready: Boolean,
    val actions: List<LobbyAction>,
    val votingId: String? = null,
    val closesAtMs: Long? = null,
    val options: List<VoteOption> = emptyList(),
    val selected: String? = null,
    val matchId: String? = null,
    val match: VoteOption? = null,
    val team: String? = null,
    val committed: Boolean = false,
    val queued: Boolean = false,
    val teamSizes: Map<String, Int> = emptyMap(),
    val matchPublic: Boolean? = null,
    val autoStartMs: Long? = null,
    val internalPhase: String? = null,
    val result: MatchResult? = null,
    val voteCounts: Map<String, Int> = emptyMap(),
    /** Connected fighters and temporary reservations. teamSizes still reports the full roster. */
    val balanceSizes: Map<String, Int> = emptyMap(),
    val joinableTeams: List<String> = emptyList(),
)

@Serializable
data class LobbyResponse(val requestId: String, val success: Boolean, val state: LobbyState? = null,
                         val message: String? = null)
