package ru.lavafrai.svogame.gameMod.server

import com.mojang.logging.LogUtils
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionPoiBlock
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.extraction.authoring.ReinforcedBlock
import ru.lavafrai.svogame.gameMod.extraction.definition.ExtractionMapDefinitionService
import ru.lavafrai.svogame.gameMod.mode.ActiveModeGuard
import ru.lavafrai.svogame.shared.models.AABB
import kotlin.math.abs
import kotlin.math.floor

object SafezoneUtils {
    var LOGGER: Logger = LogUtils.getLogger()

    fun getLogger(): Logger {
        return LOGGER
    }

    fun shouldCancelExplosion(level: Level, x: Double, y: Double, z: Double): Boolean {
        if (!ActiveModeGuard.isCtfActive() && !ActiveModeGuard.isExtractionActive()) return false
        val controller = GameController.getInstance() ?: return false
        if (!controller.isStateInitialized()) return false
        val state = controller.state
        val inGame = state as? GameServerState.InGame ?: return false

        if (ActiveModeGuard.isCtfActive()) {
            val safezones = inGame.game.mapInfo.safezones
            val dimension = level.dimension().location().toString()

            if (safezones.any { safezone ->
                    isInsideSafezone(dimension, x, y, z, safezone)
                }) {
                return true
            }
        }

        if (ActiveModeGuard.isExtractionActive() && shouldCancelExtractionExplosion(level, inGame, x, y, z)) {
            return true
        }

        return false
    }

    fun shouldCancelBlockChange(level: Level, x: Double, y: Double, z: Double): Boolean {
        return shouldCancelBlockChange(level, x, y, z, null)
    }

    fun shouldCancelBlockChange(level: Level, x: Double, y: Double, z: Double, entity: Entity?): Boolean {
        if (!ActiveModeGuard.isCtfActive() && !ActiveModeGuard.isExtractionActive()) return false
        val controller = GameController.getInstance() ?: return false
        if (!controller.isStateInitialized()) return false
        val state = controller.state
        val inGame = state as? GameServerState.InGame ?: return false

        if (ActiveModeGuard.isCtfActive()) {
            val safezones = inGame.game.mapInfo.safezones
            val dimension = level.dimension().location().toString()

            if (safezones.any { safezone ->
                    isInsideSafezone(dimension, x, y, z, safezone)
                }) {
                return true
            }
        }

        if (ActiveModeGuard.isExtractionActive() && shouldCancelExtractionBlockChange(level, x, y, z, entity)) {
            return true
        }

        return false
    }

    private fun shouldCancelExtractionBlockChange(level: Level, x: Double, y: Double, z: Double, entity: Entity?): Boolean {
        if (level.isClientSide) return false
        val pos = BlockPos(floor(x).toInt(), floor(y).toInt(), floor(z).toInt())
        val block = level.getBlockState(pos).block
        val poiBlock = block as? ExtractionPoiBlock
        if (poiBlock != null && poiBlock.poiType != ExtractionPoiType.LOOT_CONTAINER) {
            LOGGER.info("[SVOEX] Guard rejected block change reason=protected_poi pos=${pos.x},${pos.y},${pos.z} type=${poiBlock.poiType.id}")
            return true
        }
        if (block is ReinforcedBlock) {
            if ((entity as? Player)?.abilities?.instabuild == true) {
                LOGGER.info("[SVOEX] Guard allowed block change reason=creative_reinforced_break pos=${pos.x},${pos.y},${pos.z}")
                return false
            }
            LOGGER.info("[SVOEX] Guard rejected block change reason=reinforced_block pos=${pos.x},${pos.y},${pos.z}")
            return true
        }
        return false
    }

    private fun shouldCancelExtractionExplosion(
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
                isProtectedExtractionPoiType(poi.type) &&
                abs(poi.pos.x - x) <= EXTRACTION_EXPLOSION_GUARD_RADIUS &&
                abs(poi.pos.y - y) <= EXTRACTION_EXPLOSION_GUARD_RADIUS &&
                abs(poi.pos.z - z) <= EXTRACTION_EXPLOSION_GUARD_RADIUS
        }
        if (protectedPoi != null) {
            LOGGER.info("[SVOEX] Guard rejected explosion reason=protected_poi_nearby poiId=${protectedPoi.id} type=${protectedPoi.type}")
            return true
        }

        val center = BlockPos(floor(x).toInt(), floor(y).toInt(), floor(z).toInt())
        val radius = EXTRACTION_REINFORCED_SCAN_RADIUS
        for (dx in -radius..radius) {
            for (dy in -radius..radius) {
                for (dz in -radius..radius) {
                    val pos = center.offset(dx, dy, dz)
                    val block = level.getBlockState(pos).block
                    if (block is ReinforcedBlock) {
                        LOGGER.info("[SVOEX] Guard rejected explosion reason=reinforced_block_nearby pos=${pos.x},${pos.y},${pos.z}")
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun isProtectedExtractionPoiType(type: String): Boolean {
        return type == ExtractionPoiType.REVIVE_BEACON.id ||
            type == ExtractionPoiType.BOUNTY_TERMINAL.id ||
            type == ExtractionPoiType.SQUAD_SPAWN_MARKER.id ||
            type == ExtractionPoiType.EXTRACTION_ZONE_MARKER.id ||
            type == ExtractionMapDefinitionService.RUNTIME_SQUAD_SPAWN ||
            type == ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE
    }

    private fun isInsideSafezone(dimension: String, x: Double, y: Double, z: Double, safezone: AABB): Boolean {
        val normalizedDim = dimension.removePrefix("minecraft:")
        val safeDim = safezone.dimension.removePrefix("minecraft:")

        if (safeDim != normalizedDim) {
            return false
        }

        // AABB uses Int/Long usually in this project?
        // Let's check AABB definition.
        // But here inputs are Double. Safezones likely Long coordinates.
        // Assuming block coordinates for safezones.

        // Let's mimic SafezoneListener logic precisely.
        // Logic in SafezoneListener:
        // val x = entity.blockPosition().x.toLong()
        // val inX = x in safezone.minX..safezone.maxX

        // So we should convert input double to long (block pos).
        val bx = net.minecraft.util.Mth.floor(x).toLong()
        val by = net.minecraft.util.Mth.floor(y).toLong()
        val bz = net.minecraft.util.Mth.floor(z).toLong()

        return bx >= safezone.minX && bx <= safezone.maxX &&
               by >= safezone.minY && by <= safezone.maxY &&
               bz >= safezone.minZ && bz <= safezone.maxZ
    }

    private const val EXTRACTION_EXPLOSION_GUARD_RADIUS = 32.0
    private const val EXTRACTION_REINFORCED_SCAN_RADIUS = 12
}

