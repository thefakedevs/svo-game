package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.core.BlockPos
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.block.Block
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionMapDefinitionService
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionPoiDefinition
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlocks
import ru.lavafrai.svogame.gameMod.svoex.loot.LootContainerBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState

/** Owns SVOEX world preparation and definition repair for indexed blocks. */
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
                logger.warn("[SVOEX] Repair from definition failed mapId=" + mapId + " reason=" + error.message)
            }
            .getOrNull()
            ?: return false
        logger.info("[SVOEX] Repair started from definition mapId=" + mapId + " blocks=" + definition.pois.size)
        repairFromDefinition(ExtractionMatchState(mapDefinition = definition))
        return true
    }

    fun repairFromDefinition(extractionState: ExtractionMatchState) {
        val definition = extractionState.mapDefinition ?: return
        val level = server.overworld()
        var placed = 0
        var updated = 0
        var skipped = 0

        definition.pois.forEach { blockDefinition ->
            val normalizedType = indexedTypeForDefinition(blockDefinition)
            if (normalizedType == null) {
                skipped++
                logger.warn("[SVOEX] Repair skipped indexedBlockId=" + blockDefinition.id + " reason=unknown_type type=" + blockDefinition.type)
                return@forEach
            }
            val block = blockForIndexedType(normalizedType)

            if (blockDefinition.dimension != "minecraft:overworld") {
                skipped++
                logger.warn("[SVOEX] Repair skipped indexedBlockId=" + blockDefinition.id + " reason=unsupported_dimension dimension=" + blockDefinition.dimension)
                return@forEach
            }

            val pos = BlockPos(blockDefinition.pos.x.toInt(), blockDefinition.pos.y.toInt(), blockDefinition.pos.z.toInt())
            val existingType = SvoexIndexedBlockType.fromBlock(level.getBlockState(pos).block)
            if (existingType != normalizedType) {
                level.setBlock(pos, block.defaultBlockState(), 3)
                placed++
                logger.info("[SVOEX] Repair placed indexed block id=" + blockDefinition.id + " type=" + normalizedType.id + " pos=" + pos.x + "," + pos.y + "," + pos.z)
            } else {
                updated++
            }

            IndexedBlocks.recordPresent(level, pos, block)
            if (normalizedType == SvoexIndexedBlockType.LOOT_CONTAINER) {
                val blockEntity = level.getBlockEntity(pos) as? LootContainerBlockEntity
                if (blockEntity == null) {
                    skipped++
                    logger.warn("[SVOEX] Repair failed indexedBlockId=" + blockDefinition.id + " reason=missing_loot_container_block_entity pos=" + pos.x + "," + pos.y + "," + pos.z)
                    return@forEach
                }
                blockEntity.configureLootTable(lootTableIdFor(blockDefinition))
            }
        }

        logger.info("[SVOEX] Repair from definition finished mapId=" + definition.mapId + " placed=" + placed + " updated=" + updated + " skipped=" + skipped)
    }

    private fun blockForIndexedType(type: SvoexIndexedBlockType): Block = when (type) {
        SvoexIndexedBlockType.LOOT_CONTAINER -> SvoexContent.LOOT_CONTAINER.get()
        SvoexIndexedBlockType.REVIVE_BEACON -> SvoexContent.REVIVE_BEACON.get()
        SvoexIndexedBlockType.BOUNTY_TERMINAL -> SvoexContent.BOUNTY_TERMINAL.get()
        SvoexIndexedBlockType.SQUAD_SPAWN_MARKER -> SvoexContent.SQUAD_SPAWN_MARKER.get()
        SvoexIndexedBlockType.EXTRACTION_ZONE_MARKER -> SvoexContent.EXTRACTION_ZONE_MARKER.get()
    }

    private fun indexedTypeForDefinition(definition: ExtractionPoiDefinition): SvoexIndexedBlockType? {
        val normalizedType = when (definition.type) {
            ExtractionMapDefinitionService.RUNTIME_SQUAD_SPAWN -> SvoexIndexedBlockType.SQUAD_SPAWN_MARKER.id
            ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE -> SvoexIndexedBlockType.EXTRACTION_ZONE_MARKER.id
            else -> definition.type
        }
        return SvoexIndexedBlockType.fromId(normalizedType)
    }

    private fun lootTableIdFor(definition: ExtractionPoiDefinition): String {
        return definition.settings["lootTableId"]?.toString()?.trim('"')?.ifBlank { null }
            ?: definition.preset
            ?: LootContainerBlockEntity.DEFAULT_LOOT_TABLE_ID
    }
}
