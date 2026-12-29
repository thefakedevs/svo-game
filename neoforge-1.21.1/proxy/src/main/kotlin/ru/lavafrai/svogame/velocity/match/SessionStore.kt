package ru.lavafrai.svogame.velocity.match

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.match.ServerPhase.*
import ru.lavafrai.svogame.shared.models.requests.EditStopRequest
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.velocity.util.JedisConnectionHolder
import java.util.UUID

@Serializable
data class Editor(val id: String, val map: String, val mode: String, val loading: Boolean = true,
                  val pending: EditStopRequest? = null, val maintenance: Boolean = false,
                  val since: Long = System.currentTimeMillis())

/** Immutable read model. Velocity routing, tab completion and placeholders never touch Redis. */
data class MatchView(
    val phase: ServerPhase = LOBBY,
    val draft: Draft? = null,
    val ready: Set<PlayerId> = emptySet(),
    val ballot: Ballot? = null,
    val matchId: UUID? = null,
    val game: OngoingGame? = null,
    val editor: Editor? = null,
    val hasLast: Boolean = false,
    val undo: Boolean = false,
    val internalPhase: String? = null,
    val synced: Boolean = false,
) {
    fun routesToGame(uuid: UUID) = phase == IN_GAME && game?.players?.any { it.uuid == uuid } == true
}

@Serializable
internal data class SessionRecord(
    val phase: ServerPhase,
    val spec: MatchBootSpec? = null,
    val draft: Draft? = null,
    val queued: List<PlayerId> = emptyList(),
    val startedAt: Long = 0,
    val prepareSent: Boolean = false,
    val finishAt: Long? = null,
    val editor: Editor? = null,
    val last: Draft? = null,
    val cancelRequested: Boolean = false,
    val previousTeams: Map<String, String>? = null,
    val offlineSince: Map<String, Long> = emptyMap(),
)

@Serializable
internal data class RemoteMatch(val game: OngoingGame, val payload: JsonObject = JsonObject(emptyMap())) {
    fun stage(): String? = payload["phase"]?.jsonPrimitive?.contentOrNull
        ?: payload["preparationLeft"]?.jsonPrimitive?.intOrNull?.let { if (it > 0) "Preparation" else "Game" }
}

@Serializable
internal data class RemoteState(val match: RemoteMatch? = null, val map: MapId? = null,
    val modeId: GameModeId? = null, val matchId: String? = null, val editSessionId: String? = null)

internal data class RecoverySnapshot(val state: RemoteState, val result: GameFinishedResponse?)

/** The server writes the result and removes its state atomically. Read both in one transaction using only commands granted to the match service. */
internal class SessionStore(private val redis: JedisConnectionHolder) {
    private val format = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun save(session: SessionRecord) {
        redis.pooled().set(RedisPaths.PROXY_SESSION, format.encodeToString(session))
    }

    fun load(): SessionRecord? = redis.pooled().get(RedisPaths.PROXY_SESSION)?.let {
        format.decodeFromString<SessionRecord>(it)
    }

    fun remote(): RecoverySnapshot {
        val (state, result) = redis.pooled().multi().use { tx ->
            val current = tx.get(RedisPaths.SERVER_STATE_PATH)
            val finished = tx.get(RedisPaths.LAST_TRIGGER_RESULT)
            val replies = tx.exec()
            check(replies != null && replies.size == 2 && replies.none { it is Throwable }) {
                "Ошибка чтения состояния матча из Redis"
            }
            current.get() to finished.get()
        }
        return RecoverySnapshot(state?.let { format.decodeFromString<RemoteState>(it) } ?: RemoteState(),
            result?.let { format.decodeFromString<GameFinishedResponse>(it) })
    }
}
