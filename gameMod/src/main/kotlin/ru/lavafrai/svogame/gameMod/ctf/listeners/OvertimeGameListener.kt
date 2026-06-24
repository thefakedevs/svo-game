package ru.lavafrai.svogame.gameMod.ctf.listeners

import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.event.entity.living.LivingDeathEvent
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.ctf.model.ctfState
import ru.lavafrai.svogame.gameMod.ctf.model.*
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagEntity
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagUtils
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess

/**
 * Обработчик событий для системы овертаймов
 * Отслеживает события флага (поднятие, сбрасывание, доставку)
 */
class OvertimeGameListener(
    val controller: CtfGameAccess,
) {

    /**
     * Обрабатывает событие, когда игрок поднимает флаг
     */
    @SubscribeEvent
    fun onPlayerInteractEntity(event: PlayerEvent.PlayerLoggedInEvent) {
        // Этот обработчик вызывается, когда игрок взаимодействует с сущностью
        // В данном случае флагом (который является сущностью)
    }

    /**
     * Обрабатывает событие смерти флага/падения его с игрока
     * Когда игрок умирает или флаг по какой-то причине падает на землю
     */
    @SubscribeEvent
    fun onFlagDrop(event: LivingDeathEvent) {
        if (!controller.isCtfActive()) return
        val st = controller.state as? GameServerState.InGame ?: return
        if (st.phase != GamePhase.Overtime) return

        val dead = event.entity
        if (dead is FlagEntity) {
            // Флаг упал на землю
            controller.onFlagDropped()
            return
        }

        // Если умер игрок из атаки, который держал флаг
        if (dead is ServerPlayer) {
            if (FlagUtils.isCarryingFlag(dead)) {
                controller.onFlagDropped()
            }
        }
    }

    /**
     * Обрабатывает событие, когда флаг снова поднимают
     */
    fun onFlagPickup(player: ServerPlayer, flag: FlagEntity) {
        if (!controller.isCtfActive()) return
        val st = controller.state as? GameServerState.InGame ?: return
        if (st.phase != GamePhase.Overtime) return

        controller.onFlagPickedUp()
    }
}

