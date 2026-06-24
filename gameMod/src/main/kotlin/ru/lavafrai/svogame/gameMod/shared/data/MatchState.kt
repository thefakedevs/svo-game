package ru.lavafrai.svogame.gameMod.shared.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.GameModeId

/**
 * Mode-neutral envelope for an active match.
 *
 * The payload is owned, encoded and decoded by the selected mode.  Shared code
 * must only use [game] and [modeId]; it never needs to know the shape of a
 * mode's runtime state.
 */
@Serializable
data class MatchState(
    val game: OngoingGame,
    val modeId: GameModeId,
    val payload: JsonObject = JsonObject(emptyMap()),
)

fun GameServerState.InGame.withGame(game: OngoingGame): GameServerState.InGame =
    copy(match = match.copy(game = game, modeId = game.modeId))
