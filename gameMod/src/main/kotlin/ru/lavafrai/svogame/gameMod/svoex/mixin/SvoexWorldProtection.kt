package ru.lavafrai.svogame.gameMod.svoex.mixin

import com.mojang.logging.LogUtils
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlock
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.svoex.authoring.ReinforcedBlock
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionMapDefinitionService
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
        val poiBlock = block as? ExtractionPoiBlock
        if (poiBlock != null && poiBlock.poiType != ExtractionPoiType.LOOT_CONTAINER) {
            logger.info("[SVOEX] Guard rejected block change reason=protected_poi pos=${pos.x},${pos.y},${pos.z} type=${poiBlock.poiType.id}")
            return true
        }
        if (block is ReinforcedBlock) {
            if ((entity as? Player)?.abilities?.instabuild == true) {
                logger.info("[SVOEX] Guard allowed block change reason=creative_reinforced_break pos=${pos.x},${pos.y},${pos.z}")
                return false
            }
            logger.info("[SVOEX] Guard rejected block change reason=reinforced_block pos=${pos.x},${pos.y},${pos.z}")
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
        val protectedPoi = definition?.pois?.firstOrNull { poi ->
            poi.dimension == dimension &&
                poi.type != ExtractionPoiType.LOOT_CONTAINER.id &&
                isProtectedPoiType(poi.type) &&
                abs(poi.pos.x - x) <= EXPLOSION_GUARD_RADIUS &&
                abs(poi.pos.y - y) <= EXPLOSION_GUARD_RADIUS &&
                abs(poi.pos.z - z) <= EXPLOSION_GUARD_RADIUS
        }
        if (protectedPoi != null) {
            logger.info("[SVOEX] Guard rejected explosion reason=protected_poi_nearby poiId=${protectedPoi.id} type=${protectedPoi.type}")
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
                        logger.info("[SVOEX] Guard rejected explosion reason=reinforced_block_nearby pos=${pos.x},${pos.y},${pos.z}")
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun isProtectedPoiType(type: String): Boolean {
        return type == ExtractionPoiType.REVIVE_BEACON.id ||
            type == ExtractionPoiType.BOUNTY_TERMINAL.id ||
            type == ExtractionPoiType.SQUAD_SPAWN_MARKER.id ||
            type == ExtractionPoiType.EXTRACTION_ZONE_MARKER.id ||
            type == ExtractionMapDefinitionService.RUNTIME_SQUAD_SPAWN ||
            type == ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE
    }


    private const val EXPLOSION_GUARD_RADIUS = 32.0
    private const val REINFORCED_SCAN_RADIUS = 12
}
