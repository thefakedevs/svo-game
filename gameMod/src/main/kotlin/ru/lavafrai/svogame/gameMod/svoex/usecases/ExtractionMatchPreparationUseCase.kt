package ru.lavafrai.svogame.gameMod.svoex.usecases

import kotlinx.datetime.Instant
import ru.lavafrai.svogame.gameMod.common.config.ExtractionSettings
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.MatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchStateCodec
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import kotlin.time.Duration.Companion.seconds

data class PreparedExtractionMatch(
    val game: OngoingGame,
    val state: GameServerState.InGame,
)

/** Builds the initial empty Extraction match state from a prepare request. */
class ExtractionMatchPreparationUseCase(
    private val settings: ExtractionSettings,
) {
    fun prepare(request: PrepareGameRequest, now: Instant, mapInfo: MapInfoResult.Success): PreparedExtractionMatch {
        val activeEndsAt = now + settings.activeSeconds.seconds
        val matchEndsAt = activeEndsAt + settings.escalationSeconds.seconds + settings.evacuationSeconds.seconds
        val game = OngoingGame(
            gameId = request.gameId,
            modeId = request.modeId,
            startTime = now,
            players = request.players,
            attackTeam = request.attackTeam,
            defenseTeam = request.defenseTeam,
            spectatorTeam = request.spectatorTeam,
            expectedEnd = matchEndsAt,
            expectedPreparationsEnd = now,
            mapInfo = mapInfo,
            matchBootSpec = request.matchBootSpec,
        )
        val envelope = MatchState(game, GameModeIds.EXTRACTION)
        return PreparedExtractionMatch(
            game = game,
            state = GameServerState.InGame(
                envelope.copy(
                    payload = ExtractionMatchStateCodec.write(
                        envelope,
                        ExtractionMatchState(
                            phase = ExtractionPhase.ACTIVE,
                            phaseStartedAt = now,
                            phaseEndsAt = activeEndsAt,
                        ),
                    ).payload,
                ),
            ),
        )
    }
}
