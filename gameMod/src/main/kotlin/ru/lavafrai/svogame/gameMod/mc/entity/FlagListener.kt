package ru.lavafrai.svogame.gameMod.mc.entity

import com.mojang.logging.LogUtils
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.entity.player.PlayerInteractEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.server.GameController

object FlagListener {
    val logger = LogUtils.getLogger()

    @SubscribeEvent
    fun onEntityInteract(event: PlayerInteractEvent.EntityInteract) {
        logger.info("PlayerInteractEvent.EntityInteract with ${event.target}")
        val player = event.entity
        val entity = event.target

        if (entity !is FlagEntity) return
        LogUtils.getLogger().info("Start riding flag")
        val startedCarry = FlagUtils.startCarryFlag(player, entity)
        if (player.level().isClientSide) return

        if (startedCarry) {
            logger.info("Player ${player.name.string} started carrying the flag")
            event.isCanceled = true
            GameController.getInstance()?.notification?.notifyFlagRaised(player)
        }
    }

    @SubscribeEvent
    fun playerTick(event: TickEvent.PlayerTickEvent) {
        val player = event.player
        val passenger = player.firstPassenger ?: return
        if (passenger !is FlagEntity) return
        if (!player.isShiftKeyDown) return

        val stoppedCarry = FlagUtils.stopCarryFlag(player, passenger)
        if (player.level().isClientSide) return

        if (stoppedCarry) {
            val gameController = GameController.getInstance() ?: return
            logger.info("Player ${player.name.string} stopped carrying the flag")
            gameController.notification.notifyFlagDropped(player)
        }
    }
}