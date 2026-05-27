package ru.lavafrai.svogame.gameMod.mc.entity

import com.mojang.logging.LogUtils
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.entity.player.PlayerInteractEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.common.MinecraftForge
import ru.lavafrai.svogame.gameMod.api.events.FlagDeliveredEvent
import ru.lavafrai.svogame.gameMod.api.events.FlagDroppedEvent
import ru.lavafrai.svogame.gameMod.api.events.FlagPickedUpEvent
import ru.lavafrai.svogame.gameMod.data.GamePhase
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.mode.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.server.GameController
import ru.lavafrai.svogame.gameMod.util.toVec3
import ru.lavafrai.svogame.shared.models.SvoTeam

object FlagListener {
    val logger = LogUtils.getLogger()

    @SubscribeEvent
    fun onEntityInteract(event: PlayerInteractEvent.EntityInteract) {
        if (!ActiveModeGuard.isCtfActive()) return
        val player = event.entity
        val entity = event.target

        if (entity !is FlagEntity) return
        LogUtils.getLogger().info("Start riding flag")
        val startedCarry = FlagUtils.startCarryFlag(player, entity)
        if (player.level().isClientSide) return

        if (startedCarry) {
            logger.info("Player ${player.name.string} started carrying the flag")
            event.isCanceled = true
            val controller = GameController.getInstance() ?: return
            controller.notification.notifyFlagRaised(player)
            MinecraftForge.EVENT_BUS.post(FlagPickedUpEvent(player, entity))

            // Обработка для овертайма: флаг поднят
            val st = controller.state as? GameServerState.InGame
            if (st?.phase == GamePhase.Overtime) {
                controller.onFlagPickedUp()
            }
        }
    }

    @SubscribeEvent
    fun playerTick(event: TickEvent.PlayerTickEvent) {
        if (!ActiveModeGuard.isCtfActive()) return
        val player = event.player
        val passenger = player.firstPassenger ?: return
        if (passenger !is FlagEntity) return

        if (player.isShiftKeyDown) {
            val stoppedCarry = FlagUtils.stopCarryFlag(player, passenger)
            if (player.level().isClientSide) return

            if (stoppedCarry) {
                val gameController = GameController.getInstance() ?: return

                logger.info("Player ${player.name.string} stopped carrying the flag")
                gameController.notification.notifyFlagDropped(player)
                MinecraftForge.EVENT_BUS.post(FlagDroppedEvent(player, passenger))

                // Обработка для овертайма: флаг сброшен
                val st = gameController.state as? GameServerState.InGame
                if (st?.phase == GamePhase.Overtime) {
                    gameController.onFlagDropped()
                }
            }
        }

        val controller = GameController.getInstance() ?: return
        val game = controller.state as? GameServerState.InGame ?: return
        val attackSpawnDistance = player.position().distanceTo(game.game.mapInfo.attackRespawn.toVec3())
        if (attackSpawnDistance < FlagUtils.FLAG_CAPTURE_RADIUS) {
            val team = controller.teams.getPlayerTeam(player)
            if (team == SvoTeam.Attack) {
                val flag = passenger
                FlagUtils.stopCarryFlag(player, flag)
                flag.discard()
                MinecraftForge.EVENT_BUS.post(FlagDeliveredEvent(player, flag))

                // Обработка для овертайма: флаг доставлен
                if (game.phase == GamePhase.Overtime) {
                    controller.onFlagDelivered()
                } else {
                    controller.finishGame(SvoTeam.Attack)
                }
            }
        }
    }
}
