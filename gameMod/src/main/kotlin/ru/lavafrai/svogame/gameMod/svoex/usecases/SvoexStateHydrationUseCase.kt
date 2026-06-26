package ru.lavafrai.svogame.gameMod.svoex.usecases

import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionMapDefinitionService
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.gameMod.svoex.model.withExtractionState

/**
 * Restores derived SVOEX state after loading a persisted match.
 *
 * Map definitions are authored data, while squad knowledge and extraction zones are
 * match state. Keeping that reconciliation here prevents bootstrap lifecycle code
 * from knowing SVOEX persistence details.
 */
class SvoexStateHydrationUseCase(
    private val logger: Logger,
) {
    fun hydrate(state: GameServerState): GameServerState {
        if (state !is GameServerState.InGame || state.game.modeId != GameModeIds.EXTRACTION) return state
        val extraction = state.extractionState ?: return state
        if (extraction.mapDefinition != null) return state

        val mapInfo = state.game.mapInfo
        val mapId = state.game.matchBootSpec?.mapId?.id ?: mapInfo.mapId
        val definition = ExtractionMapDefinitionService.loadOrCreateTemplateDefinition(mapId, mapInfo)
            .onSuccess { loaded ->
                val report = ExtractionMapDefinitionService.validateDefinition(loaded)
                logger.info(
                    "[SVOEX] Hydrated extraction map definition mapId=${loaded.mapId} pois=${loaded.pois.size} errors=${report.errors} warnings=${report.warnings}"
                )
            }
            .onFailure { error ->
                logger.warn("[SVOEX] Extraction map definition hydration failed mapId=${mapId} reason=${error.message}")
            }
            .getOrNull()
            ?: return state

        val initiallyKnownPois = definition.pois
            .filter { poi -> poi.type != SvoexIndexedBlockType.LOOT_CONTAINER.id }
            .map { poi -> poi.id }
            .toSet()
        val repairedKnowledge = extraction.roster.sides.fold(extraction.squadKnowledge) { knowledge, side ->
            val squadId = side.squadId ?: side.id
            knowledge + (squadId to ((knowledge[squadId] ?: emptySet()) + initiallyKnownPois))
        }
        val extractionZoneIds = definition.pois
            .filter { poi ->
                poi.type == ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE ||
                    poi.type == SvoexIndexedBlockType.EXTRACTION_ZONE_MARKER.id
            }
            .sortedBy { poi -> poi.id }
            .map { poi -> poi.id }
        val expectedZones = when {
            extraction.expectedExtractionZones.isNotEmpty() -> extraction.expectedExtractionZones
            extraction.phase == ExtractionPhase.ESCALATION || extraction.phase == ExtractionPhase.EVACUATION ->
                extractionZoneIds.take(5)
            else -> extraction.expectedExtractionZones
        }
        val activeZones = when {
            extraction.activeExtractionZones.isNotEmpty() -> extraction.activeExtractionZones
            extraction.phase == ExtractionPhase.EVACUATION -> expectedZones.sorted().take(3)
            else -> extraction.activeExtractionZones
        }

        return state.withExtractionState(
            extraction.copy(
                mapDefinition = definition,
                squadKnowledge = repairedKnowledge,
                expectedExtractionZones = expectedZones,
                activeExtractionZones = activeZones,
            ),
        )
    }
}
