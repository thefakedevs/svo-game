package ru.lavafrai.svogame.gameMod.ctf.entity

import ru.lavafrai.svogame.gameMod.shared.modes.ctfRules
import com.mojang.logging.LogUtils
import net.minecraft.ChatFormatting
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.event.tick.PlayerTickEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.neoforge.common.NeoForge
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagDeliveredEvent
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagDroppedEvent
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagPickedUpEvent
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.ctf.model.*
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess
import ru.lavafrai.svogame.gameMod.shared.util.toVec3
import ru.lavafrai.svogame.shared.models.SvoTeam

class FlagListener(
    private val controller: CtfGameAccess,
) {
    val logger = LogUtils.getLogger()
    private val GLOWING_FLAG = 0x40
    private val SHARED_FLAGS_INDEX = 0
    private val FLAG_STAND_GLOW_RADIUS = 5.0
    private val FLAG_STAND_PULL_XZ_RADIUS = 3.0
    private val FLAG_STAND_MAX_BELOW_FLAG = 1.5
    private val FLAG_STAND_PULL_SPEED = 0.035
    private val FLAG_STAND_PULL_DAMPING = 0.65
    private val FLAG_STAND_SNAP_DISTANCE_SQUARED = 0.01
    private val FLAG_STAND_TARGET_Y_OFFSET = 0.5
    private val SERVER_TICK_INTERVAL = 10
    private var serverTickCounter = 0
    private val defenseHighlightedFlags = mutableMapOf<Int, FlagEntity>()

    @SubscribeEvent
    fun onEntityInteract(event: PlayerInteractEvent.EntityInteract) {
        if (!ActiveModeGuard.isCtfActive()) return
        val player = event.entity
        val entity = event.target

        if (entity !is FlagEntity) return
        if (player.level().isClientSide) return
        LogUtils.getLogger().info("Start riding flag")
        val startedCarry = FlagUtils.startCarryFlag(player, entity)

        if (startedCarry) {
            entity.isNoGravity = false
            logger.info("Player ${player.name.string} started carrying the flag")
            event.isCanceled = true
            controller.onCtfFlagRaised(player)
            NeoForge.EVENT_BUS.post(FlagPickedUpEvent(player, entity))

            // Обработка для овертайма: флаг поднят
            val st = controller.state as? GameServerState.InGame
            if (st?.phase == GamePhase.Overtime) {
                controller.onFlagPickedUp()
            }
        }
    }

    @SubscribeEvent
    fun serverTick(event: ServerTickEvent.Post) {
        if (!ActiveModeGuard.isCtfActive()) return

        val game = controller.state as? GameServerState.InGame ?: return

        val stand = game.defenseFlagStand
        if (stand != null) {
            val level = getStandLevel(event, stand.dimension)
            if (level != null) {
                pullFlagsToStand(level, stand.x.toDouble(), stand.y.toDouble(), stand.z.toDouble())
            }
        }

        serverTickCounter++
        if (serverTickCounter >= SERVER_TICK_INTERVAL) {
            serverTickCounter = 0
            sendFlagCarrierActionBar(controller)
        }

//        val stand = game.defenseFlagStand ?: return
//        val level = getStandLevel(event, stand.dimension) ?: return
//        val flags = (
//                getFlagsNearStand(level, stand.x.toDouble(), stand.y.toDouble(), stand.z.toDouble()) +
//                getCarriedFlags(controller) +
//                defenseHighlightedFlags.values
//            )
//            .filter { !it.isRemoved }
//            .distinctBy { it.id }
//
//        updateDefenseFlagGlow(
//            controller,
//            flags,
//            stand.dimension,
//            stand.x.toDouble(),
//            stand.y.toDouble(),
//            stand.z.toDouble()
//        )
    }

    @SubscribeEvent
    fun playerTick(event: PlayerTickEvent.Post) {
        if (!ActiveModeGuard.isCtfActive()) return
        val player = event.entity
        if (player.level().isClientSide) return
        val passenger = player.firstPassenger ?: return
        if (passenger !is FlagEntity) return

        if (player.isShiftKeyDown) {
            passenger.isNoGravity = false
            val stoppedCarry = FlagUtils.stopCarryFlag(player, passenger)

            if (stoppedCarry) {
                logger.info("Player ${player.name.string} stopped carrying the flag")
                controller.onCtfFlagDropped(player)
                NeoForge.EVENT_BUS.post(FlagDroppedEvent(player, passenger))

                // Обработка для овертайма: флаг сброшен
                val st = controller.state as? GameServerState.InGame
                if (st?.phase == GamePhase.Overtime) {
                    controller.onFlagDropped()
                }
                return
            }
        }

        val game = controller.state as? GameServerState.InGame ?: return
        val attackSpawnDistance = player.position().distanceTo(game.game.mapInfo.attackRespawn.toVec3())
        if (attackSpawnDistance < game.game.ctfRules.flagCaptureRadius) {
            val team = controller.teams.getPlayerTeam(player)
            if (team == SvoTeam.Attack) {
                val dimension = player.level().dimension().location().toString()
                if (game.game.mapInfo.violation("attack", dimension, player.x, player.y, player.z) != null) return
                val flag = passenger
                FlagUtils.stopCarryFlag(player, flag)
                flag.discard()
                NeoForge.EVENT_BUS.post(FlagDeliveredEvent(player, flag))

                // Обработка для овертайма: флаг доставлен
                if (game.phase == GamePhase.Overtime) {
                    controller.onFlagDelivered()
                } else {
                    controller.finishGame(SvoTeam.Attack)
                }
            }
        }
    }

    private fun getStandLevel(event: ServerTickEvent.Post, dimension: String): ServerLevel? {
        val levelKey: ResourceKey<Level> = ResourceLocation.tryParse(dimension)
            ?.let { ResourceKey.create(Registries.DIMENSION, it) }
            ?: Level.OVERWORLD

        return event.server.getLevel(levelKey)
    }

    private fun getFlagsNearStand(level: ServerLevel, standX: Double, standY: Double, standZ: Double): List<FlagEntity> {
        val radius = FLAG_STAND_GLOW_RADIUS + 1.0
        val area = AABB(
            standX - radius,
            standY - radius,
            standZ - radius,
            standX + radius + 1.0,
            standY + radius + 2.0,
            standZ + radius + 1.0
        )

        return level.getEntitiesOfClass(FlagEntity::class.java, area)
    }

    private fun pullFlagsToStand(level: ServerLevel, standX: Double, standY: Double, standZ: Double) {
        val flags = getFlagsInPullArea(level, standX, standY, standZ)
        for (flag in flags) {
            if (flag.vehicle != null) continue
            if (!canPullFlagToStand(flag, standX, standY, standZ)) {
                flag.isNoGravity = false
                continue
            }

            pullFlagToStand(flag, standX, standY, standZ)
        }
    }

    private fun getFlagsInPullArea(level: ServerLevel, standX: Double, standY: Double, standZ: Double): List<FlagEntity> {
        val area = AABB(
            standX - FLAG_STAND_PULL_XZ_RADIUS,
            standY - 4.0,
            standZ - FLAG_STAND_PULL_XZ_RADIUS,
            standX + FLAG_STAND_PULL_XZ_RADIUS + 1.0,
            standY + 4.0,
            standZ + FLAG_STAND_PULL_XZ_RADIUS + 1.0
        )

        return level.getEntitiesOfClass(FlagEntity::class.java, area)
    }

    private fun canPullFlagToStand(flag: FlagEntity, standX: Double, standY: Double, standZ: Double): Boolean {
        val standCenterX = standX + 0.5
        val standCenterZ = standZ + 0.5
        val xDistance = kotlin.math.abs(flag.x - standCenterX)
        val zDistance = kotlin.math.abs(flag.z - standCenterZ)
        val standIsTooFarBelowFlag = flag.y - standY > FLAG_STAND_MAX_BELOW_FLAG

        return xDistance <= FLAG_STAND_PULL_XZ_RADIUS &&
                zDistance <= FLAG_STAND_PULL_XZ_RADIUS &&
                !standIsTooFarBelowFlag
    }

    private fun pullFlagToStand(flag: FlagEntity, standX: Double, standY: Double, standZ: Double) {
        val target = Vec3(standX + 0.5, standY + FLAG_STAND_TARGET_Y_OFFSET, standZ + 0.5)
        val toTarget = target.subtract(flag.position())
        flag.isNoGravity = true

        if (toTarget.lengthSqr() < FLAG_STAND_SNAP_DISTANCE_SQUARED) {
            flag.deltaMovement = Vec3.ZERO
            flag.moveTo(target.x, target.y, target.z, flag.yRot, flag.xRot)
            return
        }

        val pull = toTarget.scale(FLAG_STAND_PULL_SPEED)
        flag.deltaMovement = flag.deltaMovement.scale(FLAG_STAND_PULL_DAMPING).add(pull)
        flag.hasImpulse = true
    }

    private fun getCarriedFlags(controller: CtfGameAccess): List<FlagEntity> {
        return controller.server.playerList.players.mapNotNull { player ->
            player.passengers.find { it is FlagEntity } as? FlagEntity
        }
    }

    private fun updateDefenseFlagGlow(
        controller: CtfGameAccess,
        flags: List<FlagEntity>,
        standDimension: String,
        standX: Double,
        standY: Double,
        standZ: Double
    ) {
        val standCenterX = standX + 0.5
        val standCenterY = standY + 1.0
        val standCenterZ = standZ + 0.5

        for (flag in flags) {
            val closeToStand = flag.level().dimension().location().toString() == standDimension &&
                    flag.distanceToSqr(standCenterX, standCenterY, standCenterZ) <=
                    FLAG_STAND_GLOW_RADIUS * FLAG_STAND_GLOW_RADIUS
            val carriedByAttack = (flag.vehicle as? Player)
                ?.let { controller.teams.getPlayerTeam(it) == SvoTeam.Attack } == true
            val shouldGlowForDefense = closeToStand && !carriedByAttack

            if (shouldGlowForDefense) {
                defenseHighlightedFlags[flag.id] = flag
            } else {
                defenseHighlightedFlags.remove(flag.id)
            }

            for (viewer in controller.server.playerList.players) {
                val isDefense = controller.teams.getPlayerTeam(viewer) == SvoTeam.Defense
                sendFlagGlowingPacket(viewer, flag, shouldGlowForDefense && isDefense)
            }
        }
    }

    private fun sendFlagCarrierActionBar(controller: CtfGameAccess) {
        val carrier = controller.server.playerList.players.firstOrNull { FlagUtils.isCarryingFlag(it) } ?: return
        val carrierColor = when (controller.teams.getPlayerTeam(carrier)) {
            SvoTeam.Attack -> ChatFormatting.RED
            SvoTeam.Defense -> ChatFormatting.BLUE
            SvoTeam.Spectators -> ChatFormatting.GRAY
            null -> ChatFormatting.WHITE
        }
        val message = Component.literal("Флаг у ")
            .append(Component.literal(carrier.name.string).withStyle(carrierColor))

        controller.server.playerList.players.forEach { player ->
            player.displayClientMessage(message, true)
        }
    }

    private fun sendFlagGlowingPacket(viewer: ServerPlayer, flag: FlagEntity, glowing: Boolean) {
        val currentFlags = getEntityFlags(flag)
        val newFlags = if (glowing) {
            (currentFlags.toInt() or GLOWING_FLAG).toByte()
        } else {
            (currentFlags.toInt() and GLOWING_FLAG.inv()).toByte()
        }
        val dataValues = listOf(
            SynchedEntityData.DataValue(SHARED_FLAGS_INDEX, EntityDataSerializers.BYTE, newFlags)
        )

        viewer.connection.send(ClientboundSetEntityDataPacket(flag.id, dataValues))
    }

    private fun getEntityFlags(entity: Entity): Byte {
        var flags = 0
        if (entity.isOnFire) flags = flags or 0x01
        if (entity.isShiftKeyDown) flags = flags or 0x02
        if (entity.isSprinting) flags = flags or 0x08
        if (entity.isSwimming) flags = flags or 0x10
        if (entity.isInvisible) flags = flags or 0x20
        if (entity.isCurrentlyGlowing) flags = flags or GLOWING_FLAG
        if (entity is LivingEntity && entity.isFallFlying) flags = flags or 0x80
        return flags.toByte()
    }
}
