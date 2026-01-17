package ru.lavafrai.svogame.gameMod.server

import com.mojang.logging.LogUtils
import net.minecraft.server.level.ServerLevel
import net.minecraftforge.event.entity.living.LivingDamageEvent
import net.minecraftforge.event.level.BlockEvent
import net.minecraftforge.event.level.ExplosionEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.shared.models.AABB

class SafezoneListener(
    private val controller: GameController,
) {
    private val logger = LogUtils.getLogger()

    init {
        logger.info("[SafezoneListener] Listener initialized and registered")
    }
    /**
     * Нормализует dimension, убирая префикс minecraft: если он есть
     */
    private fun normalizeDimension(dimension: String): String {
        return dimension.removePrefix("minecraft:")
    }

    /**
     * Проверяет, находится ли позиция внутри указанной сейфзоны
     */
    private fun isInsideSafezone(dimension: String, x: Long, y: Long, z: Long, safezone: AABB): Boolean {
        val normalizedDim = normalizeDimension(dimension)
        val safeDim = normalizeDimension(safezone.dimension)
        if (safeDim != normalizedDim) {
            logger.info("[SafezoneListener] Dimension mismatch: {} vs {}", normalizedDim, safeDim)
            return false
        }
        val inX = x in safezone.minX..safezone.maxX
        val inY = y in safezone.minY..safezone.maxY
        val inZ = z in safezone.minZ..safezone.maxZ
//        logger.info("[SafezoneListener] Safezone check: x({} in {}..{})={}, y({} in {}..{})={}, z({} in {}..{})={}",
//            x, safezone.minX, safezone.maxX, inX,
//            y, safezone.minY, safezone.maxY, inY,
//            z, safezone.minZ, safezone.maxZ, inZ)
        val isInside = inX && inY && inZ
        return isInside
    }

    /**
     * Проверяет, находится ли позиция внутри любой из сейфзон
     */
    private fun isInAnySafezone(dimension: String, x: Long, y: Long, z: Long, safezones: List<AABB>): Boolean {
        val result = safezones.any { isInsideSafezone(dimension, x, y, z, it) }
        return result
    }

    /**
     * Получает список сейфзон из текущего состояния игры
     */
    private fun getSafezones(): List<AABB> {
        val state = controller.state
//        logger.info("[SafezoneListener] Current state: {}", state::class.simpleName)
        val st = state as? GameServerState.InGame
        if (st == null) {
            logger.info("[SafezoneListener] State is not InGame, no safezones")
            return emptyList()
        }
        val safezones = st.game.mapInfo.safezones
//        logger.info("[SafezoneListener] Found {} safezones", safezones.size)
        return safezones
    }

    /**
     * Отменяет урон для сущностей, находящихся в сейфзонах
     */
    @SubscribeEvent
    fun onLivingDamage(event: LivingDamageEvent) {
        val entity = event.entity
        val level = entity.level() as? ServerLevel ?: return

        val safezones = getSafezones()
        if (safezones.isEmpty()) return

        val dimension = level.dimension().location().toString()
        val x = entity.blockPosition().x.toLong()
        val y = entity.blockPosition().y.toLong()
        val z = entity.blockPosition().z.toLong()
        if (isInAnySafezone(dimension, x, y, z, safezones)) {
            event.isCanceled = true
            logger.debug("[SafezoneListener] Cancelled damage for {} at ({}, {}, {})", entity.name.string, x, y, z)
        }
    }

    /**
     * Отменяет разрушение блоков в сейфзонах
     */
    @SubscribeEvent
    fun onBlockBreak(event: BlockEvent.BreakEvent) {
        val level = event.level as? ServerLevel ?: return

        val safezones = getSafezones()
        if (safezones.isEmpty()) return

        val dimension = level.dimension().location().toString()
        val pos = event.pos
        val x = pos.x.toLong()
        val y = pos.y.toLong()
        val z = pos.z.toLong()
        if (isInAnySafezone(dimension, x, y, z, safezones)) {
            event.isCanceled = true
            logger.debug("[SafezoneListener] Cancelled block break at ({}, {}, {})", x, y, z)
        }
    }

    /**
     * Отменяет размещение блоков в сейфзонах (опционально)
     */
    @SubscribeEvent
    fun onBlockPlace(event: BlockEvent.EntityPlaceEvent) {
//        logger.info("[SafezoneListener] onBlockPlace triggered")
        val level = event.level as? ServerLevel ?: run {
            logger.info("[SafezoneListener] level is not ServerLevel, skipping")
            return
        }

        val safezones = getSafezones()
//        logger.info("[SafezoneListener] safezones count: {}", safezones.size)
        if (safezones.isEmpty()) return

        val dimension = level.dimension().location().toString()
        val pos = event.pos
        val x = pos.x.toLong()
        val y = pos.y.toLong()
        val z = pos.z.toLong()
//        logger.info("[SafezoneListener] Checking position: dim={}, x={}, y={}, z={}", dimension, x, y, z)
        if (isInAnySafezone(dimension, x, y, z, safezones)) {
            event.isCanceled = true
            logger.info("[SafezoneListener] Cancelled block place at ({}, {}, {})", x, y, z)
            val player = event.entity as? net.minecraft.server.level.ServerPlayer
            if (player != null) {
                player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("safezone.blockplace.denied"))
            }
        } else {
//            logger.info("[SafezoneListener] Position not in safezone")
        }
    }

    /**
     * Защищает блоки в сейфзонах от разрушения взрывами
     */
    @SubscribeEvent
    fun onExplosion(event: ExplosionEvent.Detonate) {
        val level = event.level as? ServerLevel ?: return
        val safezones = getSafezones()
        if (safezones.isEmpty()) return

        val dimension = level.dimension().location().toString()
        val affectedBlocks = event.affectedBlocks
        val initialCount = affectedBlocks.size

        // Удаляем из списка все блоки, которые находятся в сейфзонах
        affectedBlocks.removeIf { pos ->
            val x = pos.x.toLong()
            val y = pos.y.toLong()
            val z = pos.z.toLong()
            isInAnySafezone(dimension, x, y, z, safezones)
        }

        val removedCount = initialCount - affectedBlocks.size
        if (removedCount > 0) {
            logger.debug("[SafezoneListener] Protected {} blocks from explosion in safezone", removedCount)
        }
    }
}
