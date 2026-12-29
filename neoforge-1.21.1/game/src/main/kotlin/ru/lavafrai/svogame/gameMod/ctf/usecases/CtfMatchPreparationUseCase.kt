package ru.lavafrai.svogame.gameMod.ctf.usecases

import kotlinx.datetime.Instant
import ru.lavafrai.svogame.gameMod.ctf.model.CtfMatchState
import ru.lavafrai.svogame.gameMod.ctf.model.CtfMatchStateCodec
import ru.lavafrai.svogame.gameMod.shared.modes.forMatch
import ru.lavafrai.svogame.gameMod.common.config.CtfSettings
import kotlin.time.Duration.Companion.seconds
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.MatchState
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest

data class PreparedCtfMatch(
    val game: OngoingGame,
    val state: GameServerState.InGame,
)

/** Builds initial CTF match state from a prepare request. */
class CtfMatchPreparationUseCase {
    fun prepare(request: PrepareGameRequest, now: Instant, mapInfo: MapInfoResult.Success): PreparedCtfMatch {
        val rules = CtfSettings().forMatch(request.matchBootSpec)
        val game = OngoingGame(
            gameId = request.gameId,
            modeId = request.modeId,
            startTime = now,
            players = request.players.distinctBy { it.uuid },
            attackTeam = request.attackTeam,
            defenseTeam = request.defenseTeam,
            spectatorTeam = request.spectatorTeam,
            expectedEnd = now + (rules.preparationSeconds + rules.timeoutSeconds).seconds,
            expectedPreparationsEnd = now + rules.preparationSeconds.seconds,
            mapInfo = mapInfo,
            matchBootSpec = request.matchBootSpec,
        )
        val envelope = MatchState(game, GameModeIds.CTF)
        return PreparedCtfMatch(
            game = game,
            state = GameServerState.InGame(
                envelope.copy(payload = CtfMatchStateCodec.write(envelope, CtfMatchState()).payload),
            ),
        )
    }
}
