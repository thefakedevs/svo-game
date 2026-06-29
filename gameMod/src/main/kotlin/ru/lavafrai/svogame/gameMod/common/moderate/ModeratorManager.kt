package ru.lavafrai.svogame.gameMod.common.moderate

import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Менеджер для управления режимом модерации.
 * Игроки в режиме модерации видят других игроков с эффектом свечения (Glowing),
 * но другие игроки этот эффект не видят.
 */
object ModeratorManager {
    // Множество UUID игроков, у которых включён режим модерации
    private val moderatingPlayers = ConcurrentHashMap.newKeySet<UUID>()

    // Константы для работы с флагами сущности
    private const val GLOWING_FLAG = 0x40 // Бит 6 - флаг свечения
    private const val SHARED_FLAGS_INDEX = 0 // Индекс флагов в SynchedEntityData

    /**
     * Проверяет, включён ли режим модерации для игрока
     */
    fun isModerating(player: ServerPlayer): Boolean {
        return moderatingPlayers.contains(player.uuid)
    }

    /**
     * Включает режим модерации для игрока
     */
    fun enableModeration(player: ServerPlayer) {
        moderatingPlayers.add(player.uuid)
        // Отправляем пакеты свечения для всех игроков этому модератору
        sendGlowingToModerator(player)
    }

    /**
     * Выключает режим модерации для игрока
     */
    fun disableModeration(player: ServerPlayer) {
        moderatingPlayers.remove(player.uuid)
        // Убираем эффект свечения у всех игроков для этого модератора
        removeGlowingFromModerator(player)
    }

    /**
     * Вызывается при выходе игрока с сервера
     */
    fun onPlayerDisconnect(player: ServerPlayer) {
        moderatingPlayers.remove(player.uuid)
    }

    /**
     * Отправляет пакеты свечения для всех игроков модератору
     */
    private fun sendGlowingToModerator(moderator: ServerPlayer) {
        val server = moderator.server
        for (target in server.playerList.players) {
            if (target.uuid == moderator.uuid) continue
            sendGlowingPacket(moderator, target, true)
        }
    }

    /**
     * Убирает эффект свечения для всех игроков у модератора
     */
    private fun removeGlowingFromModerator(moderator: ServerPlayer) {
        val server = moderator.server
        for (target in server.playerList.players) {
            if (target.uuid == moderator.uuid) continue
            sendGlowingPacket(moderator, target, false)
        }
    }

    /**
     * Отправляет пакет с данными о свечении только конкретному модератору
     */
    fun sendGlowingPacket(moderator: ServerPlayer, target: ServerPlayer, glowing: Boolean) {
        // Получаем текущие флаги сущности
        // В Entity.java флаги хранятся в DATA_SHARED_FLAGS_ID с индексом 0
        val currentFlags = getEntityFlags(target)
        val newFlags = if (glowing) {
            (currentFlags.toInt() or GLOWING_FLAG).toByte()
        } else {
            // Возвращаем оригинальные флаги сущности (без нашей модификации)
            currentFlags
        }

        // Создаём список DataValue напрямую для индекса 0 (флаги сущности)
        val dataValues = listOf(
            SynchedEntityData.DataValue(SHARED_FLAGS_INDEX, EntityDataSerializers.BYTE, newFlags)
        )

        val packet = ClientboundSetEntityDataPacket(target.id, dataValues)
        moderator.connection.send(packet)
    }

    /**
     * Получает текущие флаги сущности
     */
    private fun getEntityFlags(entity: ServerPlayer): Byte {
        // Используем reflection для получения приватного флага
        // или получаем через публичный метод, если доступен
        return try {
            // В Minecraft 1.20.1 можно использовать isGlowing() и другие методы
            var flags: Int = 0
            if (entity.isOnFire) flags = flags or 0x01
            if (entity.isShiftKeyDown) flags = flags or 0x02
            // bit 3 unused
            if (entity.isSprinting) flags = flags or 0x08
            if (entity.isSwimming) flags = flags or 0x10
            if (entity.isInvisible) flags = flags or 0x20
            if (entity.isCurrentlyGlowing) flags = flags or GLOWING_FLAG
            if (entity.isFallFlying) flags = flags or 0x80
            flags.toByte()
        } catch (e: Exception) {
            0
        }
    }

    /**
     * Отправляет пакет свечения всем модераторам для нового игрока
     */
    fun sendGlowingToAllModerators(server: MinecraftServer, newPlayer: ServerPlayer) {
        for (moderatorUuid in moderatingPlayers) {
            val moderator = server.playerList.getPlayer(moderatorUuid) ?: continue
            if (moderator.uuid == newPlayer.uuid) continue
            sendGlowingPacket(moderator, newPlayer, true)
        }
    }

    /**
     * Обновляет свечение для модератора, который только что зашёл
     */
    fun refreshGlowingForModerator(moderator: ServerPlayer) {
        if (!isModerating(moderator)) return
        sendGlowingToModerator(moderator)
    }
}
