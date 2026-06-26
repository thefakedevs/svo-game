package ru.lavafrai.svogame.gameMod.svoex.usecases

import com.mojang.logging.LogUtils
import kotlinx.datetime.Clock
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.shared.platform.ServerNotificationGateway
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionMapDefinitionService
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.gameMod.svoex.model.withExtractionState
import java.util.UUID

/**
 * Owns SVOEX match phase transitions and evacuation resolution.
 *
 * Bootstrap/runtime code provides state publication and side-effect hooks; this
 * use case owns the mode-specific state mutation rules.
 */
class SvoexPhaseUseCase(
    private val server: MinecraftServer,
    private val config: ServerConfig,
    private val notification: ServerNotificationGateway,
    private val publishState: (GameServerState.InGame) -> Unit,
    private val updateExtractionState: ((ExtractionMatchState) -> ExtractionMatchState) -> Unit,
    private val refreshOperationMapsForAllSquads: (ExtractionMatchState) -> Unit,
    private val clearReviveChannels: () -> Unit,
    private val finishMatch: () -> Unit,
) {
    private val logger = LogUtils.getLogger()

    fun transition(current: GameServerState.InGame, nextPhase: ExtractionPhase) {
        val extraction = current.extractionState ?: return
        val nowMillis = Clock.System.now().toEpochMilliseconds()
        val durationMillis = when (nextPhase) {
            ExtractionPhase.ACTIVE -> config.extraction.activeSeconds.coerceAtLeast(1L) * 1000L
            ExtractionPhase.ESCALATION -> config.extraction.escalationSeconds.coerceAtLeast(1L) * 1000L
            ExtractionPhase.EVACUATION -> config.extraction.evacuationSeconds.coerceAtLeast(1L) * 1000L
            ExtractionPhase.WARMUP,
            ExtractionPhase.FINISHED -> 0L
        }

        val updated = when (nextPhase) {
            ExtractionPhase.ESCALATION -> {
                val expected = selectExpectedExtractionZones(extraction)
                logger.info("[SVOEX] Evacuation candidates revealed count=${expected.size}")
                logger.info("[SVOEX] Extraction escalation started expectedZones=${expected.joinToString(",")}")
                notification.sendGenericMessage("[SVOEX] Extraction escalation started. Possible evac zones: ${expected.size}")
                extraction.copy(
                    phase = nextPhase,
                    phaseEndsAtEpochMillis = nowMillis + durationMillis,
                    expectedExtractionZones = expected,
                )
            }

            ExtractionPhase.EVACUATION -> {
                val active = selectActiveExtractionZones(extraction)
                logger.info("[SVOEX] Evacuation phase started selectedZones=${active.joinToString(",")}")
                logger.info("[SVOEX] Extraction evacuation started activeZones=${active.joinToString(",")}")
                notification.sendGenericMessage("[SVOEX] Evacuation started. Active evac zones: ${active.size}")
                extraction.copy(
                    phase = nextPhase,
                    phaseEndsAtEpochMillis = nowMillis + durationMillis,
                    activeExtractionZones = active,
                )
            }

            else -> {
                logger.info("[SVOEX] Phase changed old=${extraction.phase} new=$nextPhase")
                notification.sendGenericMessage("[SVOEX] Extraction phase: $nextPhase")
                extraction.copy(
                    phase = nextPhase,
                    phaseEndsAtEpochMillis = nowMillis + durationMillis,
                )
            }
        }

        publishState(current.withExtractionState(updated))
        refreshOperationMapsForAllSquads(updated)
        if (nextPhase == ExtractionPhase.EVACUATION) {
            clearReviveChannels()
        }
    }

    fun complete(current: GameServerState.InGame) {
        when (current.extractionState?.phase) {
            ExtractionPhase.ACTIVE -> transition(current, ExtractionPhase.ESCALATION)
            ExtractionPhase.ESCALATION -> transition(current, ExtractionPhase.EVACUATION)
            ExtractionPhase.EVACUATION -> finish(current)
            ExtractionPhase.WARMUP -> transition(current, ExtractionPhase.ACTIVE)
            ExtractionPhase.FINISHED,
            null -> Unit
        }
    }

    fun finish(current: GameServerState.InGame) {
        val extraction = current.extractionState ?: return
        val evacuatedPlayers = current.game.players
            .mapNotNull { playerId -> server.playerList.getPlayer(playerId.uuid) }
            .filter { player ->
                (extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE) == ExtractionPlayerStatus.ALIVE &&
                    isPlayerInsideActiveExtractionZone(player, extraction)
            }
            .map { it.uuid.toString() }
            .toSet()

        val finalScore = extraction.score.mapValues { (squadId, baseScore) ->
            val evacuatedInSquad = evacuatedPlayers.count { playerUuid ->
                findSquadId(UUID.fromString(playerUuid), extraction) == squadId
            }
            val multiplierPercent = 100 + config.extraction.finaleExtractionMultiplierPercent.coerceAtLeast(0) * evacuatedInSquad
            val score = baseScore * multiplierPercent / 100
            logger.info("[SVOEX] Evacuation multiplier applied squad=$squadId evacuated=$evacuatedInSquad multiplier=${multiplierPercent / 100.0}")
            logger.info("[SVOEX] Extraction finale score squad=$squadId base=$baseScore evacuated=$evacuatedInSquad final=$score")
            score
        }

        logger.info("[SVOEX] Match finished winner=- scores=$finalScore")
        logger.info("[SVOEX] Extraction match finished evacuatedPlayers=${evacuatedPlayers.size} activeZones=${extraction.activeExtractionZones.joinToString(",")}")
        notification.sendGenericMessage("[SVOEX] Extraction finished. Evacuated players: ${evacuatedPlayers.size}")
        updateExtractionState {
            it.copy(
                phase = ExtractionPhase.FINISHED,
                phaseEndsAtEpochMillis = Clock.System.now().toEpochMilliseconds(),
                evacuatedPlayers = evacuatedPlayers,
                score = finalScore,
            )
        }
        finishMatch()
    }

    fun isPlayerInsideActiveExtractionZone(player: ServerPlayer, extraction: ExtractionMatchState): Boolean {
        val activeZoneIds = extraction.activeExtractionZones.toSet()
        if (activeZoneIds.isEmpty()) return false
        return extraction.mapDefinition
            ?.pois
            ?.filter { it.id in activeZoneIds }
            ?.any { poi ->
                val radius = poi.settings["radius"]?.toString()?.trim('"')?.toDoubleOrNull() ?: 12.0
                val minX = poi.pos.x.toDouble() - radius
                val maxX = poi.pos.x.toDouble() + radius
                val minZ = poi.pos.z.toDouble() - radius
                val maxZ = poi.pos.z.toDouble() + radius
                player.x in minX..maxX && player.z in minZ..maxZ
            }
            ?: false
    }

    private fun selectExpectedExtractionZones(extraction: ExtractionMatchState): List<String> {
        return extraction.mapDefinition
            ?.pois
            ?.filter { it.type == ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE || it.type == SvoexIndexedBlockType.EXTRACTION_ZONE_MARKER.id }
            ?.sortedBy { it.id }
            ?.map { it.id }
            ?.take(5)
            ?: emptyList()
    }

    private fun selectActiveExtractionZones(extraction: ExtractionMatchState): List<String> {
        val expected = extraction.expectedExtractionZones.takeIf { it.isNotEmpty() } ?: selectExpectedExtractionZones(extraction)
        return expected.sorted().take(3)
    }

    private fun findSquadId(playerUuid: UUID, extraction: ExtractionMatchState): String? {
        return extraction.roster.sides
            .firstOrNull { side -> side.players.any { it.uuid == playerUuid } }
            ?.let { side -> side.squadId ?: side.id }
    }
}
