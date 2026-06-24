package ru.lavafrai.svogame.gameMod.ctf.listeners

import com.mojang.logging.LogUtils
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.event.entity.living.LivingAttackEvent
import net.minecraftforge.event.level.BlockEvent
import net.minecraftforge.event.level.ExplosionEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess
import ru.lavafrai.svogame.shared.models.AABB

class SafezoneListener(
    private val controller: CtfGameAccess,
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
        if (!controller.isCtfActive()) return emptyList()
        val state = controller.state
        val st = state as? GameServerState.InGame
        if (st == null) {
            logger.info("[SafezoneListener] State is not InGame, no safezones")
            return emptyList()
        }
        val safezones = st.game.mapInfo.safezones
        return safezones
    }

    /**
     * Отменяет урон для сущностей, находящихся в сейфзонах
     */
    @SubscribeEvent
    fun onLivingDamage(event: LivingAttackEvent) {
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

            val player = event.player as? ServerPlayer
            player?.connection?.send(ClientboundBlockUpdatePacket(level, pos))

            logger.debug("[SafezoneListener] Cancelled block break at ({}, {}, {})", x, y, z)
        }
    }

    /**
     * Отменяет размещение блоков в сейфзонах (опционально)
     */
    @SubscribeEvent
    fun onBlockPlace(event: BlockEvent.EntityPlaceEvent) {
        val level = event.level as? ServerLevel ?: run {
            logger.info("[SafezoneListener] level is not ServerLevel, skipping")
            return
        }

        val safezones = getSafezones()
        if (safezones.isEmpty()) return

        val dimension = level.dimension().location().toString()
        val pos = event.pos
        val x = pos.x.toLong()
        val y = pos.y.toLong()
        val z = pos.z.toLong()
        if (isInAnySafezone(dimension, x, y, z, safezones)) {
            event.isCanceled = true
            logger.info("[SafezoneListener] Cancelled block place at ({}, {}, {})", x, y, z)
            val player = event.entity as? ServerPlayer
            if (player != null) {
                player.sendSystemMessage(Component.translatable("safezone.blockplace.denied"))
                player.connection.send(ClientboundBlockUpdatePacket(level, pos))
            }
        }
    }

    /**
     * Защищает блоки в сейфзонах от разрушения взрывами
     */
    @SubscribeEvent
    fun onExplosion(event: ExplosionEvent.Detonate) {
        logger.debug("[SafezoneListener] onExplosion.Detonate triggered")
        val level = event.level as? ServerLevel ?: return
        val safezones = getSafezones()
        if (safezones.isEmpty()) return

        val dimension = level.dimension().location().toString()
        val affectedBlocks = event.affectedBlocks
        val affectedEntities = event.affectedEntities
        val initialCount = affectedBlocks.size
        val explosionPos = event.explosion.position
        if (isInAnySafezone(dimension, explosionPos.x.toLong(), explosionPos.y.toLong(), explosionPos.z.toLong(), safezones)) {
            affectedBlocks.clear()
            affectedEntities.clear()
            logger.debug("[SafezoneListener] Explosion inside safezone - all effects cancelled")
            return
        }

        var preventedEntities = 0
        var preventedBlocks = 0
        affectedBlocks.removeIf { pos ->
            val x = pos.x.toLong()
            val y = pos.y.toLong()
            val z = pos.z.toLong()
            val toBePrevented = isInAnySafezone(dimension, x, y, z, safezones)
            preventedBlocks += if (toBePrevented) 1 else 0
            toBePrevented
        }
        affectedEntities.removeIf { entity ->
            val pos = entity.blockPosition()
            val x = pos.x.toLong()
            val y = pos.y.toLong()
            val z = pos.z.toLong()
            val toBePrevented = isInAnySafezone(dimension, x, y, z, safezones)
            preventedEntities += if (toBePrevented) 1 else 0
            toBePrevented
        }

        if (preventedEntities > 0 || preventedBlocks > 0) {
            logger.debug("[SafezoneListener] Protected {} blocks and {} entities from explosion at ({}, {}, {})", preventedBlocks, preventedEntities, explosionPos.x, explosionPos.y, explosionPos.z)
        }
    }

    @SubscribeEvent
    fun onExplosion(event: ExplosionEvent.Start) {
        logger.debug("[SafezoneListener] onExplosion.start triggered")
    }
}
