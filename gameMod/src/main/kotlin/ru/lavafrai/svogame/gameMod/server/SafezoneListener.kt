package ru.lavafrai.svogame.gameMod.server

import net.minecraft.server.level.ServerLevel
import net.minecraftforge.event.entity.living.LivingDamageEvent
import net.minecraftforge.event.level.BlockEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.shared.models.AABB

class SafezoneListener(
    private val controller: GameController,
) {
    /**
     * Проверяет, находится ли позиция внутри указанной сейфзоны
     */
    private fun isInsideSafezone(dimension: String, x: Long, y: Long, z: Long, safezone: AABB): Boolean {
        if (safezone.dimension != dimension) {
            return false
        }
        val isInside = x in safezone.minX..safezone.maxX &&
               y in safezone.minY..safezone.maxY &&
               z in safezone.minZ..safezone.maxZ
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
        val st = controller.state as? GameServerState.InGame
        if (st == null) {
            return emptyList()
        }
        return st.game.mapInfo.safezones
    }

    /**
     * Отменяет урон для сущностей, находящихся в сейфзонах
     */
    @SubscribeEvent
    fun onLivingDamage(event: LivingDamageEvent) {
        val entity = event.entity
        val level = entity.level() as? ServerLevel
        if (level == null) {
            return
        }

        val safezones = getSafezones()
        if (safezones.isEmpty()) {
            return
        }

        val dimension = level.dimension().location().toString()
        val x = entity.blockPosition().x.toLong()
        val y = entity.blockPosition().y.toLong()
        val z = entity.blockPosition().z.toLong()

        if (isInAnySafezone(dimension, x, y, z, safezones)) {
            event.isCanceled = true
        } else {
        }
    }

    /**
     * Отменяет разрушение блоков в сейфзонах
     */
    @SubscribeEvent
    fun onBlockBreak(event: BlockEvent.BreakEvent) {
        val level = event.level as? ServerLevel
        if (level == null) {
            return
        }

        val safezones = getSafezones()
        if (safezones.isEmpty()) {
            return
        }

        val dimension = level.dimension().location().toString()
        val pos = event.pos
        val x = pos.x.toLong()
        val y = pos.y.toLong()
        val z = pos.z.toLong()


        if (isInAnySafezone(dimension, x, y, z, safezones)) {
            event.isCanceled = true
        }
    }

    /**
     * Отменяет размещение блоков в сейфзонах (опционально)
     */
    @SubscribeEvent
    fun onBlockPlace(event: BlockEvent.EntityPlaceEvent) {
        val level = event.level as? ServerLevel
        if (level == null) {
            return
        }

        val safezones = getSafezones()
        if (safezones.isEmpty()) {
            return
        }

        val dimension = level.dimension().location().toString()
        val pos = event.pos
        val x = pos.x.toLong()
        val y = pos.y.toLong()
        val z = pos.z.toLong()

        if (isInAnySafezone(dimension, x, y, z, safezones)) {
            event.isCanceled = true
            val player = event.entity as? net.minecraft.server.level.ServerPlayer
            if (player != null) {
                player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("safezone.blockplace.denied"))
            } else {
            }
        } else {
        }
    }
}
