package ru.lavafrai.svogame.gameMod.common.moderate

import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.eventbus.api.SubscribeEvent

/**
 * Listener для обработки событий, связанных с режимом модерации
 */
class ModeratorListener(private val runtimeEnabled: () -> Boolean) {

    private var tickCounter = 0
    private val updateInterval = 10 // Обновлять каждую секунду (20 тиков)

    /**
     * При заходе игрока отправляем его со свечением всем модераторам
     */
    @SubscribeEvent
    fun onPlayerJoin(event: PlayerEvent.PlayerLoggedInEvent) {
        if (!runtimeEnabled()) return
        val player = event.entity as? ServerPlayer ?: return

        // Если этот игрок был модератором - обновляем его свечение для всех
        ModeratorManager.refreshGlowingForModerator(player)

        // Отправляем свечение этого игрока всем активным модераторам
        ModeratorManager.sendGlowingToAllModerators(player.server, player)
    }

    /**
     * При выходе игрока убираем его из списка модераторов
     */
    @SubscribeEvent
    fun onPlayerLogout(event: PlayerEvent.PlayerLoggedOutEvent) {
        if (!runtimeEnabled()) return
        val player = event.entity as? ServerPlayer ?: return
        ModeratorManager.onPlayerDisconnect(player)
    }

    /**
     * Периодически обновляем свечение для модераторов
     * (на случай если клиент потерял пакет или игрок телепортировался)
     */
    @SubscribeEvent
    fun onServerTick(event: TickEvent.ServerTickEvent) {
        if (!runtimeEnabled()) return
        if (event.phase != TickEvent.Phase.END) return

        tickCounter++
        if (tickCounter < updateInterval) return
        tickCounter = 0

        val server = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer() ?: return

        for (player in server.playerList.players) {
            if (ModeratorManager.isModerating(player)) {
                // Обновляем свечение для этого модератора
                for (target in server.playerList.players) {
                    if (target.uuid == player.uuid) continue
                    ModeratorManager.sendGlowingPacket(player, target, true)
                }
            }
        }
    }
}
