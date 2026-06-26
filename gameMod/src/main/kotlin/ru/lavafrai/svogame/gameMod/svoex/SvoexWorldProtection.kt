package ru.lavafrai.svogame.gameMod.svoex

import com.mojang.logging.LogUtils
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.authoring.ReinforcedBlock
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionMapDefinitionService
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import kotlin.math.abs
import kotlin.math.floor

/** SVOEX world-protection rules, called by the platform mixin adapter. */
object SvoexWorldProtection {
    private val logger = LogUtils.getLogger()

    fun shouldCancelBlockChange(level: Level, x: Double, y: Double, z: Double, entity: Entity?): Boolean {
        if (level.isClientSide) return false
        val pos = BlockPos(floor(x).toInt(), floor(y).toInt(), floor(z).toInt())
        val block = level.getBlockState(pos).block
        val indexedType = SvoexIndexedBlockType.fromBlock(block)
        if (indexedType != null && indexedType != SvoexIndexedBlockType.LOOT_CONTAINER) {
            logger.info("[SVOEX] Guard rejected block change reason=protected_indexed_block pos=" + pos.x + "," + pos.y + "," + pos.z + " type=" + indexedType.id)
            return true
        }
        if (block is ReinforcedBlock) {
            if ((entity as? Player)?.abilities?.instabuild == true) {
                logger.info("[SVOEX] Guard allowed block change reason=creative_reinforced_break pos=" + pos.x + "," + pos.y + "," + pos.z)
                return false
            }
            logger.info("[SVOEX] Guard rejected block change reason=reinforced_block pos=" + pos.x + "," + pos.y + "," + pos.z)
            return true
        }
        return false
    }

    fun shouldCancelExplosion(
        level: Level,
        inGame: GameServerState.InGame,
        x: Double,
        y: Double,
        z: Double,
    ): Boolean {
        if (level.isClientSide) return false
        val dimension = level.dimension().location().toString()
        val definition = inGame.extractionState?.mapDefinition
        val protectedBlock = definition?.pois?.firstOrNull { blockDefinition ->
            blockDefinition.dimension == dimension &&
                blockDefinition.type != SvoexIndexedBlockType.LOOT_CONTAINER.id &&
                isProtectedIndexedType(blockDefinition.type) &&
                abs(blockDefinition.pos.x - x) <= EXPLOSION_GUARD_RADIUS &&
                abs(blockDefinition.pos.y - y) <= EXPLOSION_GUARD_RADIUS &&
                abs(blockDefinition.pos.z - z) <= EXPLOSION_GUARD_RADIUS
        }
        if (protectedBlock != null) {
            logger.info("[SVOEX] Guard rejected explosion reason=protected_indexed_block_nearby id=" + protectedBlock.id + " type=" + protectedBlock.type)
            return true
        }

        val center = BlockPos(floor(x).toInt(), floor(y).toInt(), floor(z).toInt())
        val radius = REINFORCED_SCAN_RADIUS
        for (dx in -radius..radius) {
            for (dy in -radius..radius) {
                for (dz in -radius..radius) {
                    val pos = center.offset(dx, dy, dz)
                    val block = level.getBlockState(pos).block
                    if (block is ReinforcedBlock) {
                        logger.info("[SVOEX] Guard rejected explosion reason=reinforced_block_nearby pos=" + pos.x + "," + pos.y + "," + pos.z)
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun isProtectedIndexedType(type: String): Boolean {
        return type == SvoexIndexedBlockType.REVIVE_BEACON.id ||
            type == SvoexIndexedBlockType.BOUNTY_TERMINAL.id ||
            type == SvoexIndexedBlockType.SQUAD_SPAWN_MARKER.id ||
            type == SvoexIndexedBlockType.EXTRACTION_ZONE_MARKER.id ||
            type == ExtractionMapDefinitionService.RUNTIME_SQUAD_SPAWN ||
            type == ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE
    }

    private const val EXPLOSION_GUARD_RADIUS = 32.0
    private const val REINFORCED_SCAN_RADIUS = 12
}
