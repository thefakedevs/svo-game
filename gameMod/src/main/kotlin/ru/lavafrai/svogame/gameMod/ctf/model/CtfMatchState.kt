package ru.lavafrai.svogame.gameMod.ctf.model

import kotlinx.datetime.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.MatchState
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.serializers.InstantSerializer

/** CTF-owned payload stored inside the generic [MatchState] envelope. */
@Serializable
data class CtfMatchState(
    val phase: GamePhase = GamePhase.Preparation,
    val defenseFlagStand: Coordinates? = null,
    @Serializable(InstantSerializer::class) val overtimeStartTime: Instant? = null,
    @Serializable(InstantSerializer::class) val flagDroppedTime: Instant? = null,
)

object CtfMatchStateCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun read(match: MatchState): CtfMatchState? =
        match.takeIf { it.modeId == GameModeIds.CTF }
            ?.let { json.decodeFromJsonElement<CtfMatchState>(it.payload) }

    fun write(match: MatchState, state: CtfMatchState): MatchState =
        match.copy(payload = json.encodeToJsonElement(state).jsonObject)
}

val GameServerState.InGame.ctfState: CtfMatchState?
    get() = CtfMatchStateCodec.read(match)

val GameServerState.InGame.phase: GamePhase?
    get() = ctfState?.phase

val GameServerState.InGame.defenseFlagStand: Coordinates?
    get() = ctfState?.defenseFlagStand

val GameServerState.InGame.overtimeStartTime: Instant?
    get() = ctfState?.overtimeStartTime

val GameServerState.InGame.flagDroppedTime: Instant?
    get() = ctfState?.flagDroppedTime

fun GameServerState.InGame.withCtfState(state: CtfMatchState): GameServerState.InGame =
    copy(match = CtfMatchStateCodec.write(match, state))
