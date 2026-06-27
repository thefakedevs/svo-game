package ru.lavafrai.svogame.gameMod.svoex.usecases

import kotlinx.datetime.Instant
import net.minecraft.server.MinecraftServer
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionMapDefinitionService
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockDefinitions
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import kotlin.time.Duration.Companion.seconds

data class PreparedExtractionMatch(
    val game: OngoingGame,
    val extraction: ExtractionMatchState,
)

/** Builds SVOEX match state from transport boot data. */
class SvoexMatchPreparationUseCase(
    private val server: MinecraftServer,
    private val logger: Logger,
    private val config: ServerConfig,
) {
    fun prepare(
        bootSpec: MatchBootSpec,
        now: Instant,
        mapInfo: MapInfoResult.Success,
    ): PreparedExtractionMatch {
        val roster = bootSpec.roster
        val players = (roster.sides.flatMap { it.players } + roster.spectators).distinctBy { it.uuid }
        val indexedSnapshots = SvoexIndexedBlockDefinitions.snapshots(server)
        val mapDefinition = if (indexedSnapshots.isNotEmpty()) {
            ExtractionMapDefinitionService.buildDefinition(bootSpec.mapId.id, mapInfo, indexedSnapshots).also { definition ->
                val report = ExtractionMapDefinitionService.validateDefinition(definition)
                logger.info(
                    "[SVOEX] Indexed map definition built mapId=${definition.mapId} blocks=${indexedSnapshots.size} errors=${report.errors} warnings=${report.warnings}"
                )
            }
        } else {
            ExtractionMapDefinitionService.loadOrCreateTemplateDefinition(bootSpec.mapId.id, mapInfo)
                .onSuccess { definition ->
                    val report = ExtractionMapDefinitionService.validateDefinition(definition)
                    logger.info(
                        "[SVOEX] Generated map definition loaded mapId=${definition.mapId} pois=${definition.pois.size} errors=${report.errors} warnings=${report.warnings}"
                    )
                }
                .onFailure { error ->
                    logger.warn("[SVOEX] Generated map definition not loaded mapId=${bootSpec.mapId.id} reason=${error.message}")
                }
                .getOrNull()
        }
val extractionState = ExtractionMatchState(
            phase = ExtractionPhase.WARMUP,
            phaseEndsAtEpochMillis = now.toEpochMilliseconds(),
            roster = roster,
            playerTeamCache = roster.sides.flatMap { side -> side.players.map { it.uuid.toString() to side.id } }.toMap() +
                roster.spectators.associate { it.uuid.toString() to TeamManager.EXTRACTION_OBSERVERS_TEAM_ID },
            mapDefinition = mapDefinition,
            matchSeed = bootSpec.matchId.mostSignificantBits xor bootSpec.matchId.leastSignificantBits,
            playerStatuses = players.associate { it.uuid.toString() to ExtractionPlayerStatus.ALIVE },
            score = roster.sides.associate { it.id to 0 },
        )
        logger.info("[SVOEX] Match prepare started matchId=${bootSpec.matchId} mapId=${bootSpec.mapId.id} squads=${roster.sides.size}")

        val ongoingGame = OngoingGame(
            gameId = bootSpec.matchId,
            modeId = GameModeIds.EXTRACTION,
            startTime = now,
            players = players,
            attackTeam = emptyList(),
            defenseTeam = emptyList(),
            spectatorTeam = roster.spectators,
            expectedEnd = now + totalDurationSeconds().seconds,
            expectedPreparationsEnd = now,
            mapInfo = mapInfo,
            matchBootSpec = bootSpec,
        )

        return PreparedExtractionMatch(ongoingGame, extractionState)
    }


    private fun totalDurationSeconds(): Long {
        val extraction = config.extraction
        return extraction.activeSeconds.coerceAtLeast(1L) +
            extraction.escalationSeconds.coerceAtLeast(1L) +
            extraction.evacuationSeconds.coerceAtLeast(1L)
    }
}
