package ru.lavafrai.svogame.gameMod.svoex.usecases

import kotlinx.datetime.Instant
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.MatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchStateCodec
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec

data class PreparedSvoexMatchStart(
    val game: OngoingGame,
    val state: GameServerState.InGame,
    val extraction: ExtractionMatchState,
)

/** Converts SVOEX transport input into the mode-owned initial match state. */
class SvoexMatchStartUseCase(
    private val preparation: SvoexMatchPreparationUseCase,
) {
    fun prepare(
        now: Instant,
        mapInfo: MapInfoResult.Success,
        bootSpec: MatchBootSpec?,
    ): Result<PreparedSvoexMatchStart> {
        val spec = bootSpec
            ?: return Result.failure(IllegalStateException("Extraction MatchBootSpec is missing"))
        return runCatching {
            val prepared = preparation.prepare(spec, now, mapInfo)
            val envelope = MatchState(prepared.game, GameModeIds.EXTRACTION)
            PreparedSvoexMatchStart(
                game = prepared.game,
                extraction = prepared.extraction,
                state = GameServerState.InGame(
                    ExtractionMatchStateCodec.write(envelope, prepared.extraction),
                ),
            )
        }
    }
}
