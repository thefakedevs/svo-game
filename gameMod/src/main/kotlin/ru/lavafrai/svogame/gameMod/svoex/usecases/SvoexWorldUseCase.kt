package ru.lavafrai.svogame.gameMod.svoex.usecases

import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import net.minecraft.core.BlockPos
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.Block
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlock
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionBlockPos
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionMapDefinitionService
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionPoiDefinition
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState

/** Owns SVOEX world preparation, live local POI registration and definition repair. */
class SvoexWorldUseCase(
    private val server: MinecraftServer,
    private val logger: Logger,
    private val teams: TeamManager,
    private val operationMaps: SvoexOperationMapUseCase,
    private val stateProvider: () -> GameServerState,
    private val updateExtractionState: ((ExtractionMatchState) -> ExtractionMatchState) -> Unit,
) {
    fun prepare(extractionState: ExtractionMatchState) {
        teams.prepareTeams()
        teams.prepareExtractionSquads(extractionState.roster)
        repairFromDefinition(extractionState)
    }

    fun repairFromDefinition(mapId: String): Boolean {
        val definition = ExtractionMapDefinitionService.loadDefinition(mapId)
            .onFailure { error ->
                logger.warn("[SVOEX] Repair from definition failed mapId=$mapId reason=${error.message}")
            }
            .getOrNull()
            ?: return false
        logger.info("[SVOEX] Repair started from definition mapId=$mapId pois=${definition.pois.size}")
        repairFromDefinition(ExtractionMatchState(mapDefinition = definition))
        return true
    }

    fun repairFromDefinition(extractionState: ExtractionMatchState) {
        val definition = extractionState.mapDefinition ?: return
        val level = server.overworld()
        var placed = 0
        var updated = 0
        var skipped = 0

        definition.pois.forEach { poi ->
            val block = blockForPoiDefinition(poi)
            val type = poiTypeForDefinition(poi)
            if (block == null || type == null) {
                skipped++
                logger.warn("[SVOEX] Repair skipped poiId=${poi.id} reason=unknown_type type=${poi.type}")
                return@forEach
            }

            if (poi.dimension != "minecraft:overworld") {
                skipped++
                logger.warn("[SVOEX] Repair skipped poiId=${poi.id} reason=unsupported_dimension dimension=${poi.dimension}")
                return@forEach
            }

            val pos = BlockPos(poi.pos.x.toInt(), poi.pos.y.toInt(), poi.pos.z.toInt())
            val existingBlock = level.getBlockState(pos).block
            if (existingBlock !is ExtractionPoiBlock || existingBlock.poiType != type) {
                level.setBlock(pos, block.defaultBlockState(), 3)
                placed++
                logger.info("[SVOEX] Repair placed missing poi poiId=${poi.id} type=${poi.type} pos=${pos.x},${pos.y},${pos.z}")
            } else {
                updated++
            }

            val blockEntity = level.getBlockEntity(pos) as? ExtractionPoiBlockEntity
            if (blockEntity == null) {
                skipped++
                logger.warn("[SVOEX] Repair failed poiId=${poi.id} reason=missing_block_entity pos=${pos.x},${pos.y},${pos.z}")
                return@forEach
            }

            blockEntity.poiId = poi.id
            blockEntity.poiType = type.id
            blockEntity.preset = poi.preset ?: type.defaultPreset
            blockEntity.settingsJson = poi.settings.toString()
            blockEntity.setChanged()
        }

        logger.info("[SVOEX] Repair from definition finished mapId=${definition.mapId} placed=$placed updated=$updated skipped=$skipped")
    }

    fun registerRuntimePoi(blockEntity: ExtractionPoiBlockEntity): Boolean {
        val current = stateProvider() as? GameServerState.InGame ?: return false
        val extraction = current.extractionState ?: return false
        val level = blockEntity.level as? ServerLevel ?: return false
        if (level.server !== server) return false

        val definition = extraction.mapDefinition ?: return false
        val poi = ExtractionPoiDefinition(
            id = blockEntity.poiId,
            type = blockEntity.poiType,
            pos = ExtractionBlockPos(
                x = blockEntity.blockPos.x.toLong(),
                y = blockEntity.blockPos.y.toLong(),
                z = blockEntity.blockPos.z.toLong(),
            ),
            dimension = level.dimension().location().toString(),
            facing = "north",
            preset = blockEntity.preset,
            settings = runCatching { Json.parseToJsonElement(blockEntity.settingsJson).jsonObject }
                .getOrDefault(JsonObject(emptyMap())),
        )
        if (definition.bounds?.contains(poi.pos) == false) {
            logger.warn("[SVOEX] Local runtime POI ignored outside map bounds poiId=${poi.id}")
            return false
        }

        updateExtractionState { currentExtraction ->
            val currentDefinition = currentExtraction.mapDefinition ?: return@updateExtractionState currentExtraction
            val updatedDefinition = currentDefinition.copy(
                pois = (currentDefinition.pois.filterNot { it.id == poi.id } + poi)
                    .sortedWith(compareBy<ExtractionPoiDefinition> { it.type }.thenBy { it.id }),
            )
            val updatedKnowledge = currentExtraction.roster.sides.associate { side ->
                val squadId = side.squadId ?: side.id
                squadId to ((currentExtraction.squadKnowledge[squadId] ?: emptySet()) + poi.id)
            }
            currentExtraction.copy(mapDefinition = updatedDefinition, squadKnowledge = updatedKnowledge)
        }
        val updated = (stateProvider() as? GameServerState.InGame)?.extractionState ?: return false
        operationMaps.refreshAllSquads(updated)
        logger.info("[SVOEX] Local runtime POI registered poiId=${poi.id} type=${poi.type}")
        return true
    }

    private fun blockForPoiType(type: String): Block? = when (type) {
        ExtractionPoiType.LOOT_CONTAINER.id -> SvoexContent.LOOT_CONTAINER.get()
        ExtractionPoiType.REVIVE_BEACON.id -> SvoexContent.REVIVE_BEACON.get()
        ExtractionPoiType.BOUNTY_TERMINAL.id -> SvoexContent.BOUNTY_TERMINAL.get()
        ExtractionPoiType.SQUAD_SPAWN_MARKER.id -> SvoexContent.SQUAD_SPAWN_MARKER.get()
        ExtractionPoiType.EXTRACTION_ZONE_MARKER.id -> SvoexContent.EXTRACTION_ZONE_MARKER.get()
        else -> null
    }

    private fun blockForPoiDefinition(poi: ExtractionPoiDefinition): Block? {
        val normalizedType = when (poi.type) {
            ExtractionMapDefinitionService.RUNTIME_SQUAD_SPAWN -> ExtractionPoiType.SQUAD_SPAWN_MARKER.id
            ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE -> ExtractionPoiType.EXTRACTION_ZONE_MARKER.id
            else -> poi.type
        }
        return blockForPoiType(normalizedType)
    }

    private fun poiTypeForDefinition(poi: ExtractionPoiDefinition): ExtractionPoiType? {
        return when (poi.type) {
            ExtractionMapDefinitionService.RUNTIME_SQUAD_SPAWN -> ExtractionPoiType.SQUAD_SPAWN_MARKER
            ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE -> ExtractionPoiType.EXTRACTION_ZONE_MARKER
            else -> ExtractionPoiType.fromId(poi.type)
        }
    }
}
