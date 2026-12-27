package ru.lavafrai.svogame.gameMod.svoex.channel

import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.component.CustomData
import com.mojang.logging.LogUtils
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.BossEvent
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameType
import net.neoforged.neoforge.event.tick.ServerTickEvent
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent
import net.neoforged.bus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.common.config.ExtractionSettings
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.platform.ServerBossBarRegistry
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.svoex.dogtag.SvoexDogTagEntityRules
import ru.lavafrai.svogame.gameMod.svoex.dogtag.SvoexDogTagReviveRegistry
import ru.lavafrai.svogame.gameMod.svoex.item.DogTagData
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.gameMod.svoex.spectator.SvoexSpectatorBridge
import ru.lavafrai.svogame.gameMod.svoex.state.SvoexPlayerLifeState
import ru.lavafrai.svogame.gameMod.svoex.state.SvoexPlayerStateStorage
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.sqrt

class SvoexChannelListener(
    private val controller: CtfGameAccess,
    private val settings: ExtractionSettings,
) {
    private val logger = LogUtils.getLogger()
    private val bossBars = ServerBossBarRegistry()

    @SubscribeEvent
    fun onRightClickBlock(event: PlayerInteractEvent.RightClickBlock) {
        if (!isExtractionActive()) return
        if (event.hand != InteractionHand.MAIN_HAND) return
        val player = event.entity as? ServerPlayer ?: return
        val level = player.level() as? ServerLevel ?: return
        val kind = channelKind(level, event.pos) ?: return
        val held = player.getItemInHand(event.hand)
        val key = channelKey(level, event.pos)
        logger.info(
            "[SVOEX][CHANNEL][INTERACT] player=${playerSummary(player)} kind=$kind key=$key pos=${posSummary(event.pos)} " +
                "sneaking=${player.isShiftKeyDown} held=${stackSummary(held)} team=${controller.teams.getExtractionSquadId(player)}"
        )

        event.isCanceled = true
        event.cancellationResult = InteractionResult.SUCCESS

        if (player.isShiftKeyDown) {
            cancelByPlayer(player, level, event.pos)
            return
        }

        if (!held.isDogTag()) {
            logger.info("[SVOEX][CHANNEL][REJECT] reason=not_dogtag player=${playerSummary(player)} kind=$kind key=$key held=${stackSummary(held)}")
            player.action("svoex.channel.error.hold_dogtag")
            return
        }

        startChannel(player, level, event.pos, kind, held)
    }

    @SubscribeEvent
    fun onPlayerLogout(event: PlayerEvent.PlayerLoggedOutEvent) {
        if (!isExtractionActive()) return
        val player = event.entity as? ServerPlayer ?: return
        val storage = SvoexChannelStorage.data(player.server)
        val affected = storage.all().filter { it.actorUuid == player.uuid || it.ownerUuid == player.uuid }
        logger.info("[SVOEX][CHANNEL][LOGOUT] player=${playerSummary(player)} affectedChannels=${affected.size}")
        affected.forEach { cancelChannel(storage, it, "svoex.channel.cancel.reason.offline", dropTag = true) }
    }

    @SubscribeEvent
    fun onServerTick(event: ServerTickEvent.Post) {
        if (!isExtractionActive()) {
            bossBars.clearAll()
            return
        }

        val storage = SvoexChannelStorage.data(controller.server)
        storage.all().forEach { channel -> tickChannel(storage, channel) }
    }

    private fun startChannel(player: ServerPlayer, level: ServerLevel, pos: BlockPos, kind: SvoexChannelKind, held: ItemStack) {
        val storage = SvoexChannelStorage.data(player.server)
        val key = channelKey(level, pos)
        val phase = currentExtractionPhase()
        logger.info("[SVOEX][CHANNEL][START_REQUEST] player=${playerSummary(player)} kind=$kind key=$key phase=$phase tag=${dogTagSummary(held)} activeChannels=${storage.all().size}")
        if (kind == SvoexChannelKind.REVIVE && phase == ExtractionPhase.EVACUATION) {
            logger.info("[SVOEX][CHANNEL][REJECT] reason=revive_disabled_in_evacuation player=${playerSummary(player)} kind=$kind key=$key phase=$phase")
            player.action("svoex.channel.error.revive_disabled_phase")
            return
        }
        if (storage.get(key) != null) {
            logger.info("[SVOEX][CHANNEL][REJECT] reason=block_busy player=${playerSummary(player)} kind=$kind key=$key existing=${storage.get(key)?.let(::channelSummary)}")
            player.action("svoex.channel.error.busy")
            return
        }

        val teamId = controller.teams.getExtractionSquadId(player)
        if (teamId == null) {
            logger.info("[SVOEX][CHANNEL][REJECT] reason=no_squad player=${playerSummary(player)} kind=$kind key=$key")
            player.action("svoex.channel.error.no_squad")
            return
        }
        if (!SvoexSpectatorBridge.isPlayerAlive(player)) {
            logger.info("[SVOEX][CHANNEL][REJECT] reason=actor_not_alive player=${playerSummary(player)} kind=$kind key=$key lifeState=${SvoexPlayerStateStorage.data(player.server).lifeState(player.uuid)}")
            player.action("svoex.channel.error.actor_not_alive")
            return
        }

        val data = DogTagData.from(held)
        val validation = when (kind) {
            SvoexChannelKind.REVIVE -> validateRevive(player, teamId, data)
            SvoexChannelKind.BOUNTY -> validateBounty(player, teamId, data)
        }
        if (validation != null) {
            logger.info(
                "[SVOEX][CHANNEL][REJECT] reason=${validation.key} player=${playerSummary(player)} kind=$kind key=$key " +
                    "team=$teamId tag=${dogTagDataSummary(data)} ownerState=${data.ownerUuid?.let { SvoexPlayerStateStorage.data(player.server).lifeState(it) }}"
            )
            player.action(validation.key, *validation.args)
            return
        }

        if (data.ownerUuid != null && storage.all().any { it.ownerUuid == data.ownerUuid }) {
            logger.info("[SVOEX][CHANNEL][REJECT] reason=owner_busy player=${playerSummary(player)} kind=$kind key=$key tag=${dogTagDataSummary(data)} busy=${storage.all().filter { it.ownerUuid == data.ownerUuid }.joinToString { channelSummary(it) }}")
            player.action("svoex.channel.error.owner_busy")
            return
        }

        val inserted = held.copy()
        inserted.count = 1
        normalizeInsertedOfflineTag(player, inserted)
        held.shrink(1)

        val durationTicks = channelDurationTicks(kind)
        val channel = SvoexActiveChannel(
            key = key,
            kind = kind,
            dimension = dimensionId(level),
            pos = pos.immutable(),
            actorUuid = player.uuid,
            teamId = teamId,
            ownerUuid = data.ownerUuid,
            ownerShowName = data.ownerShowName,
            ownerTeamId = data.teamId,
            insertedTag = inserted,
            startedAtGameTime = level.gameTime,
            durationTicks = durationTicks,
        )
        if (!storage.put(channel)) {
            player.inventory.placeItemBackInInventory(inserted.copy())
            logger.warn("[SVOEX][CHANNEL][REJECT] reason=storage_put_race player=${playerSummary(player)} channel=${channelSummary(channel)}")
            player.action("svoex.channel.error.busy")
            return
        }

        val ownerName = ownerName(channel)
        messageTeam(teamId, Component.translatable(startedKey(kind), ownerName), "started.${kind.name.lowercase()}")
        renderChannel(level, channel, 0.0f)
        playChannelSound(level, channel, SoundEvents.BEACON_ACTIVATE, volume = 1.0f)
        spawnChannelStartBurst(level, channel)
        logger.info(
            "[SVOEX][CHANNEL][STARTED] ${channelSummary(channel)} durationTicks=$durationTicks radius=${settings.channelRadius} " +
                "tag=${dogTagSummary(inserted)} participants=${participantSnapshot(level, channel)}"
        )
    }

    private fun tickChannel(storage: SvoexChannelStorage, channel: SvoexActiveChannel) {
        val level = levelById(channel.dimension)
        if (level == null) {
            logger.warn("[SVOEX][CHANNEL][TICK_FAIL] reason=dimension_missing ${channelSummary(channel)}")
            cancelChannel(storage, channel, "svoex.channel.cancel.reason.invalid_block", dropTag = false)
            return
        }
        loadChunk(level, channel.pos)

        if (channel.restored) {
            logger.info("[SVOEX][CHANNEL][RESTORED] persistent channel found after restart; dropping inserted tag ${channelSummary(channel)} tag=${dogTagSummary(channel.insertedTag)}")
            cancelChannel(storage, channel, "svoex.channel.cancel.reason.restart", dropTag = true)
            return
        }
        if (channelKind(level, channel.pos) != channel.kind) {
            logger.warn("[SVOEX][CHANNEL][TICK_FAIL] reason=block_changed ${channelSummary(channel)} actualKind=${channelKind(level, channel.pos)}")
            cancelChannel(storage, channel, "svoex.channel.cancel.reason.invalid_block", dropTag = true)
            return
        }
        if (!hasRequiredParticipant(level, channel)) {
            logger.info("[SVOEX][CHANNEL][TICK_FAIL] reason=no_required_participant ${channelSummary(channel)} participants=${participantSnapshot(level, channel)}")
            cancelChannel(storage, channel, "svoex.channel.cancel.reason.out_of_range", dropTag = true)
            return
        }

        val elapsed = (level.gameTime - channel.startedAtGameTime).coerceAtLeast(0L)
        val progress = elapsed.toFloat() / channel.durationTicks.toFloat()
        if (level.gameTime % HEARTBEAT_INTERVAL_TICKS == 0L) {
            logger.info(
                "[SVOEX][CHANNEL][HEARTBEAT] ${channelSummary(channel)} elapsed=$elapsed/${channel.durationTicks} " +
                    "progress=${"%.2f".format(progress.coerceIn(0.0f, 1.0f))} participants=${participantSnapshot(level, channel)}"
            )
            playChannelSound(level, channel, SoundEvents.BEACON_AMBIENT, volume = 0.25f)
        }
        renderChannel(level, channel, progress)
        spawnChannelParticles(level, channel)

        if (elapsed >= channel.durationTicks) {
            logger.info("[SVOEX][CHANNEL][COMPLETE_REQUEST] ${channelSummary(channel)} elapsed=$elapsed tag=${dogTagSummary(channel.insertedTag)}")
            completeChannel(storage, level, channel)
        }
    }

    private fun completeChannel(storage: SvoexChannelStorage, level: ServerLevel, channel: SvoexActiveChannel) {
        when (channel.kind) {
            SvoexChannelKind.REVIVE -> completeRevive(storage, level, channel)
            SvoexChannelKind.BOUNTY -> completeBounty(storage, level, channel)
        }
    }

    private fun completeRevive(storage: SvoexChannelStorage, level: ServerLevel, channel: SvoexActiveChannel) {
        val ownerUuid = channel.ownerUuid
        if (ownerUuid == null) {
            logger.warn("[SVOEX][CHANNEL][REVIVE_FAIL] reason=owner_missing ${channelSummary(channel)} tag=${dogTagSummary(channel.insertedTag)}")
            consumeInvalidChannel(storage, channel, "svoex.channel.cancel.reason.state_changed")
            return
        }
        val owner = controller.server.playerList.getPlayer(ownerUuid)
        if (owner == null) {
            logger.info("[SVOEX][CHANNEL][REVIVE_FAIL] reason=owner_offline ${channelSummary(channel)}")
            cancelChannel(storage, channel, "svoex.channel.cancel.reason.owner_offline", dropTag = true)
            return
        }
        if (!isReviveTargetRespawned(owner)) {
            logger.warn("[SVOEX][CHANNEL][REVIVE_FAIL] reason=owner_not_respawned owner=${playerSummary(owner)} ${channelSummary(channel)}")
            cancelChannel(storage, channel, "svoex.channel.cancel.reason.owner_not_respawned", dropTag = true)
            return
        }
        val state = SvoexPlayerStateStorage.data(controller.server).lifeState(ownerUuid)
        if (state != SvoexPlayerLifeState.DOWN) {
            logger.info("[SVOEX][CHANNEL][REVIVE_FAIL] reason=state_changed ownerState=$state owner=${playerSummary(owner)} ${channelSummary(channel)}")
            consumeInvalidChannel(storage, channel, "svoex.channel.cancel.reason.state_changed")
            return
        }

        logger.info("[SVOEX][CHANNEL][REVIVE_APPLY] owner=${playerSummary(owner)} beforeState=$state ${channelSummary(channel)}")
        storage.remove(channel.key)
        bossBars.clear(bossKey(channel))
        SvoexDogTagReviveRegistry.data(controller.server).remove(ownerUuid)
        SvoexSpectatorBridge.markAlive(owner)
        controller.preparePlayer(owner)
        owner.setGameMode(GameType.SURVIVAL)
        owner.setCamera(owner)
        owner.teleportTo(
            level,
            channel.pos.x.toDouble() + 0.5,
            channel.pos.y.toDouble() + 2.0,
            channel.pos.z.toDouble() + 0.5,
            owner.yRot,
            owner.xRot,
        )
        owner.health = owner.maxHealth
        owner.foodData.foodLevel = 20
        owner.foodData.setSaturation(5.0f)
        val afterOwner = controller.server.playerList.getPlayer(ownerUuid)
        val afterState = SvoexPlayerStateStorage.data(controller.server).lifeState(ownerUuid)
        if (afterOwner == null || afterState != SvoexPlayerLifeState.ALIVE || !isReviveTargetRespawned(afterOwner)) {
            logger.error("[SVOEX][CHANNEL][REVIVE_POSTCHECK_FAIL] ownerUuid=$ownerUuid online=${afterOwner != null} afterState=$afterState respawned=${afterOwner?.let(::isReviveTargetRespawned)} ${channelSummary(channel)}")
            messageTeam(channel.teamId, Component.translatable("svoex.channel.error.revive_failed_postcheck", ownerName(channel)), "revive.postcheck_failed")
            return
        }
        playChannelSound(level, channel, SoundEvents.BEACON_POWER_SELECT, volume = 1.0f)
        spawnChannelCompleteBurst(level, channel)
        messageTeam(channel.teamId, Component.translatable("svoex.channel.completed.revive", ownerName(channel)), "completed.revive")
        logger.info("[SVOEX][CHANNEL][REVIVE_DONE] owner=${playerSummary(afterOwner)} afterState=$afterState pos=${posSummary(afterOwner.blockPosition())} ${channelSummary(channel)}")
    }

    private fun completeBounty(storage: SvoexChannelStorage, level: ServerLevel, channel: SvoexActiveChannel) {
        val ownerUuid = channel.ownerUuid
        val ownerState = ownerUuid?.let { SvoexPlayerStateStorage.data(controller.server).lifeState(it) }
        if (ownerUuid != null && SvoexSpectatorBridge.isPlayerAlive(controller.server, ownerUuid)) {
            logger.info("[SVOEX][CHANNEL][BOUNTY_FAIL] reason=owner_alive ownerState=$ownerState ${channelSummary(channel)} tag=${dogTagSummary(channel.insertedTag)}")
            consumeInvalidChannel(storage, channel, "svoex.channel.cancel.reason.state_changed")
            return
        }

        storage.remove(channel.key)
        bossBars.clear(bossKey(channel))
        logger.info("[SVOEX][CHANNEL][BOUNTY_APPLY] ownerStateBefore=$ownerState ${channelSummary(channel)} tag=${dogTagSummary(channel.insertedTag)}")
        if (ownerUuid != null) {
            SvoexDogTagReviveRegistry.data(controller.server).remove(ownerUuid)
            SvoexSpectatorBridge.markEliminated(controller.server, ownerUuid, channel.ownerTeamId, channel.ownerShowName)
        }
        val score = if (DogTagData.from(channel.insertedTag).isSquadWipe) SQUAD_WIPE_SCORE else BOUNTY_SCORE
        val total = storage.addBountyScore(channel.teamId, score)
        messageTeam(channel.teamId, Component.translatable("svoex.channel.completed.bounty", ownerName(channel), score, total), "completed.bounty")
        channel.ownerTeamId?.let { ownerTeam ->
            messageTeam(ownerTeam, Component.translatable("svoex.channel.owner.confirmed", ownerName(channel)), "owner.confirmed")
            titleTeam(
                ownerTeam,
                Component.translatable("svoex.title.bounty.confirmed"),
                Component.translatable("svoex.subtitle.bounty.confirmed", ownerName(channel)),
            )
        }
        val ownerStateAfter = ownerUuid?.let { SvoexPlayerStateStorage.data(controller.server).lifeState(it) }
        playChannelSound(level, channel, SoundEvents.BEACON_POWER_SELECT, volume = 1.0f)
        spawnChannelCompleteBurst(level, channel)
        logger.info("[SVOEX][CHANNEL][BOUNTY_DONE] score=$score total=$total ownerStateAfter=$ownerStateAfter ${channelSummary(channel)}")
    }

    private fun validateRevive(player: ServerPlayer, teamId: String, data: DogTagData): Reject? {
        val ownerUuid = data.ownerUuid ?: return Reject("svoex.channel.error.revive_unknown")
        if (!sameSquadId(data.teamId, teamId)) return Reject("svoex.channel.error.revive_enemy")
        val owner = player.server.playerList.getPlayer(ownerUuid) ?: return Reject("svoex.channel.error.revive_offline")
        if (!isReviveTargetRespawned(owner)) return Reject("svoex.channel.error.revive_not_respawned")
        return when (SvoexPlayerStateStorage.data(player.server).lifeState(owner.uuid)) {
            SvoexPlayerLifeState.ALIVE -> Reject("svoex.channel.error.revive_alive")
            SvoexPlayerLifeState.ELIMINATED -> Reject("svoex.channel.error.revive_eliminated")
            SvoexPlayerLifeState.DOWN -> null
        }
    }

    private fun validateBounty(player: ServerPlayer, teamId: String, data: DogTagData): Reject? {
        if (sameSquadId(data.teamId, teamId)) return Reject("svoex.channel.error.bounty_ally")
        val ownerUuid = data.ownerUuid ?: return null
        if (SvoexSpectatorBridge.isPlayerAlive(player.server, ownerUuid)) return Reject("svoex.channel.error.bounty_alive")
        return null
    }

    private fun normalizeInsertedOfflineTag(player: ServerPlayer, stack: ItemStack) {
        val data = DogTagData.from(stack)
        val ownerUuid = data.ownerUuid ?: return
        if (!data.allowsRevive) return
        val beforeState = SvoexPlayerStateStorage.data(player.server).lifeState(ownerUuid)
        logger.info("[SVOEX][CHANNEL][TAG_NORMALIZE] revivable offline tag inserted by=${playerSummary(player)} owner=$ownerUuid beforeState=$beforeState tag=${dogTagDataSummary(data)}")
        SvoexDogTagReviveRegistry.data(player.server).remove(ownerUuid)
        SvoexSpectatorBridge.markDown(player, ownerUuid, data.teamId, data.ownerShowName)
        CustomData.update(DataComponents.CUSTOM_DATA, stack) { tag ->
            tag.putBoolean(DogTagData.ALLOWS_REVIVE, false)
            tag.putBoolean(DogTagData.IS_SQUAD_WIPE, SvoexSpectatorBridge.isSquadWiped(player, data.teamId))
        }
        SvoexSpectatorBridge.eliminateSquadIfWiped(player, data.teamId)
        logger.info("[SVOEX][CHANNEL][TAG_NORMALIZE_DONE] owner=$ownerUuid afterState=${SvoexPlayerStateStorage.data(player.server).lifeState(ownerUuid)} tag=${dogTagSummary(stack)}")
    }

    private fun hasRequiredParticipant(level: ServerLevel, channel: SvoexActiveChannel): Boolean {
        return when (channel.kind) {
            SvoexChannelKind.BOUNTY -> {
                val actor = controller.server.playerList.getPlayer(channel.actorUuid) ?: return false
                SvoexSpectatorBridge.isPlayerAlive(actor) && isNear(actor, level, channel.pos)
            }
            SvoexChannelKind.REVIVE -> teamPlayers(channel.teamId).any { player ->
                SvoexSpectatorBridge.isPlayerAlive(player) && isNear(player, level, channel.pos)
            }
        }
    }

    private fun cancelByPlayer(player: ServerPlayer, level: ServerLevel, pos: BlockPos) {
        val storage = SvoexChannelStorage.data(player.server)
        val key = channelKey(level, pos)
        val channel = storage.get(key)
        logger.info("[SVOEX][CHANNEL][CANCEL_REQUEST] player=${playerSummary(player)} key=$key found=${channel != null} channel=${channel?.let(::channelSummary)}")
        if (channel == null) {
            player.action("svoex.channel.error.not_active")
            return
        }
        val playerTeam = controller.teams.getExtractionSquadId(player)
        if (!player.hasPermissions(2) && !sameSquadId(playerTeam, channel.teamId)) {
            logger.info("[SVOEX][CHANNEL][CANCEL_REJECT] reason=wrong_team player=${playerSummary(player)} playerTeam=$playerTeam channel=${channelSummary(channel)}")
            player.action("svoex.channel.error.cannot_cancel")
            return
        }
        cancelChannel(storage, channel, "svoex.channel.cancel.reason.manual", dropTag = true)
    }

    private fun cancelChannel(storage: SvoexChannelStorage, channel: SvoexActiveChannel, reasonKey: String, dropTag: Boolean) {
        storage.remove(channel.key)
        bossBars.clear(bossKey(channel))
        var droppedEntity: UUID? = null
        if (dropTag) {
            levelById(channel.dimension)?.let { level ->
                loadChunk(level, channel.pos)
                playChannelSound(level, channel, SoundEvents.BEACON_DEACTIVATE, volume = 0.8f)
                spawnChannelCancelBurst(level, channel)
                droppedEntity = dropInsertedTag(level, channel.pos, channel.insertedTag)
            }
        } else {
            levelById(channel.dimension)?.let { level ->
                playChannelSound(level, channel, SoundEvents.BEACON_DEACTIVATE, volume = 0.8f)
                spawnChannelCancelBurst(level, channel)
            }
        }
        messageTeam(channel.teamId, Component.translatable("svoex.channel.cancelled", operationName(channel.kind), Component.translatable(reasonKey)), "cancelled")
        logger.info(
            "[SVOEX][CHANNEL][CANCELLED] reason=$reasonKey dropTag=$dropTag droppedEntity=$droppedEntity " +
                "${channelSummary(channel)} tag=${dogTagSummary(channel.insertedTag)}"
        )
    }

    private fun consumeInvalidChannel(storage: SvoexChannelStorage, channel: SvoexActiveChannel, reasonKey: String) {
        storage.remove(channel.key)
        bossBars.clear(bossKey(channel))
        levelById(channel.dimension)?.let { level ->
            playChannelSound(level, channel, SoundEvents.BEACON_DEACTIVATE, volume = 0.8f)
            spawnChannelCancelBurst(level, channel)
        }
        messageTeam(channel.teamId, Component.translatable("svoex.channel.consumed_invalid", operationName(channel.kind), Component.translatable(reasonKey)), "consumed_invalid")
        logger.info("[SVOEX][CHANNEL][CONSUMED_INVALID] reason=$reasonKey ${channelSummary(channel)} tag=${dogTagSummary(channel.insertedTag)}")
    }

    private fun renderChannel(level: ServerLevel, channel: SvoexActiveChannel, progress: Float) {
        val remainingTicks = (channel.durationTicks - (level.gameTime - channel.startedAtGameTime)).coerceAtLeast(0L)
        val seconds = ceil(remainingTicks / 20.0).toInt()
        val key = when (channel.kind) {
            SvoexChannelKind.REVIVE -> "svoex.bossbar.revive"
            SvoexChannelKind.BOUNTY -> "svoex.bossbar.bounty"
        }
        val color = when (channel.kind) {
            SvoexChannelKind.REVIVE -> BossEvent.BossBarColor.GREEN
            SvoexChannelKind.BOUNTY -> BossEvent.BossBarColor.RED
        }
        val recipients = teamPlayers(channel.teamId)
        bossBars.render(
            bossKey(channel),
            Component.translatable(key, ownerName(channel), seconds),
            color,
            progress,
            recipients,
        )
    }

    private fun spawnChannelParticles(level: ServerLevel, channel: SvoexActiveChannel) {
        if (level.gameTime % PARTICLE_INTERVAL_TICKS != 0L) return
        val type = when (channel.kind) {
            SvoexChannelKind.REVIVE -> ParticleTypes.HAPPY_VILLAGER
            SvoexChannelKind.BOUNTY -> ParticleTypes.ENCHANT
        }
        level.sendParticles(
            type,
            channel.pos.x.toDouble() + 0.5,
            channel.pos.y.toDouble() + 1.0,
            channel.pos.z.toDouble() + 0.5,
            12,
            0.35,
            0.45,
            0.35,
            0.02,
        )
    }


    private fun spawnChannelStartBurst(level: ServerLevel, channel: SvoexActiveChannel) {
        level.sendParticles(
            ParticleTypes.END_ROD,
            channel.pos.x.toDouble() + 0.5,
            channel.pos.y.toDouble() + 1.0,
            channel.pos.z.toDouble() + 0.5,
            20,
            0.45,
            0.65,
            0.45,
            0.04,
        )
        logger.info("[SVOEX][CHANNEL][FX] event=start ${channelSummary(channel)}")
    }

    private fun spawnChannelCompleteBurst(level: ServerLevel, channel: SvoexActiveChannel) {
        val primary = when (channel.kind) {
            SvoexChannelKind.REVIVE -> ParticleTypes.HAPPY_VILLAGER
            SvoexChannelKind.BOUNTY -> ParticleTypes.ENCHANT
        }
        level.sendParticles(
            primary,
            channel.pos.x.toDouble() + 0.5,
            channel.pos.y.toDouble() + 1.15,
            channel.pos.z.toDouble() + 0.5,
            36,
            0.75,
            0.85,
            0.75,
            0.08,
        )
        level.sendParticles(
            ParticleTypes.END_ROD,
            channel.pos.x.toDouble() + 0.5,
            channel.pos.y.toDouble() + 1.0,
            channel.pos.z.toDouble() + 0.5,
            18,
            0.45,
            0.55,
            0.45,
            0.05,
        )
        logger.info("[SVOEX][CHANNEL][FX] event=complete ${channelSummary(channel)}")
    }

    private fun spawnChannelCancelBurst(level: ServerLevel, channel: SvoexActiveChannel) {
        level.sendParticles(
            ParticleTypes.SMOKE,
            channel.pos.x.toDouble() + 0.5,
            channel.pos.y.toDouble() + 1.0,
            channel.pos.z.toDouble() + 0.5,
            18,
            0.55,
            0.45,
            0.55,
            0.03,
        )
        logger.info("[SVOEX][CHANNEL][FX] event=cancel ${channelSummary(channel)}")
    }

    private fun dropInsertedTag(level: ServerLevel, pos: BlockPos, stack: ItemStack): UUID {
        val entity = ItemEntity(
            level,
            pos.x.toDouble() + 0.5,
            pos.y.toDouble() + 1.05,
            pos.z.toDouble() + 0.5,
            stack.copy(),
        )
        SvoexDogTagEntityRules.normalize(entity)
        entity.setPickUpDelay(DOG_TAG_PICKUP_DELAY_TICKS)
        level.addFreshEntity(entity)
        logger.info("[SVOEX][CHANNEL][DROP_TAG] entity=${entity.uuid} pos=${posSummary(entity.blockPosition())} tag=${dogTagSummary(entity.item)}")
        return entity.uuid
    }

    private fun channelKind(level: ServerLevel, pos: BlockPos): SvoexChannelKind? {
        val block = level.getBlockState(pos).block
        return when (block) {
            SvoexContent.REVIVE_BEACON.get() -> SvoexChannelKind.REVIVE
            SvoexContent.BOUNTY_TERMINAL.get() -> SvoexChannelKind.BOUNTY
            else -> null
        }
    }

    private fun teamPlayers(teamId: String): List<ServerPlayer> {
        val byScoreboard = controller.server.playerList.players.filter { player ->
            sameSquadId(controller.teams.getExtractionSquadId(player), teamId)
        }
        val rosterPlayers = currentGame()?.matchBootSpec?.roster?.sides
            ?.firstOrNull { sameSquadId(it.id, teamId) }
            ?.players
            ?.mapNotNull { controller.server.playerList.getPlayer(it.uuid) }
            .orEmpty()
        return (byScoreboard + rosterPlayers).distinctBy { it.uuid }
    }

    private fun messageTeam(teamId: String, message: Component, event: String) {
        val recipients = teamPlayers(teamId)
        logger.info("[SVOEX][CHANNEL][MESSAGE_TEAM] event=$event team=$teamId recipients=${recipients.map { it.scoreboardName }} messageKeyOrText=${message.string}")
        recipients.forEach { it.sendSystemMessage(message) }
    }

    private fun titleTeam(teamId: String, title: Component, subtitle: Component) {
        val recipients = teamPlayers(teamId)
        logger.info("[SVOEX][CHANNEL][TITLE_TEAM] team=$teamId recipients=${recipients.map { it.scoreboardName }} title=${title.string} subtitle=${subtitle.string}")
        recipients.forEach { player ->
            player.connection.send(ClientboundSetTitlesAnimationPacket(10, 60, 10))
            player.connection.send(ClientboundSetSubtitleTextPacket(subtitle))
            player.connection.send(ClientboundSetTitleTextPacket(title))
        }
    }

    private fun playChannelSound(level: ServerLevel, channel: SvoexActiveChannel, sound: SoundEvent, volume: Float) {
        val pitch = when (channel.kind) {
            SvoexChannelKind.REVIVE -> 1.25f
            SvoexChannelKind.BOUNTY -> 0.75f
        }
        level.playSound(
            null,
            channel.pos,
            sound,
            SoundSource.BLOCKS,
            volume,
            pitch,
        )
        logger.info("[SVOEX][CHANNEL][SOUND] sound=$sound volume=$volume pitch=$pitch ${channelSummary(channel)}")
    }

    private fun isNear(player: ServerPlayer, level: ServerLevel, pos: BlockPos): Boolean {
        if (player.level() != level) return false
        val radius = settings.channelRadius.coerceAtLeast(1.0)
        return player.distanceToSqr(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5) <= radius * radius
    }

    private fun isReviveTargetRespawned(player: ServerPlayer): Boolean = player.isAlive

    private fun channelDurationTicks(kind: SvoexChannelKind): Int {
        val seconds = when (kind) {
            SvoexChannelKind.REVIVE -> settings.reviveChannelSeconds
            SvoexChannelKind.BOUNTY -> settings.bountyChannelSeconds
        }
        return (seconds * 20L).coerceAtLeast(1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun ownerName(channel: SvoexActiveChannel): Component =
        channel.ownerShowName?.let(Component::literal) ?: Component.translatable("svoex.dogtag.owner.unknown")

    private fun operationName(kind: SvoexChannelKind): Component = Component.translatable(
        when (kind) {
            SvoexChannelKind.REVIVE -> "svoex.operation.revive"
            SvoexChannelKind.BOUNTY -> "svoex.operation.bounty"
        }
    )

    private fun startedKey(kind: SvoexChannelKind): String = when (kind) {
        SvoexChannelKind.REVIVE -> "svoex.channel.started.revive"
        SvoexChannelKind.BOUNTY -> "svoex.channel.started.bounty"
    }

    private fun bossKey(channel: SvoexActiveChannel): String = "svoex:${channel.key}"

    private fun channelKey(level: ServerLevel, pos: BlockPos): String = "${dimensionId(level)}:${pos.x}:${pos.y}:${pos.z}"

    private fun dimensionId(level: ServerLevel): String = level.dimension().location().toString()

    private fun levelById(dimension: String): ServerLevel? {
        val location = ResourceLocation.tryParse(dimension) ?: return null
        val key = ResourceKey.create(Registries.DIMENSION, location)
        return controller.server.getLevel(key)
    }

    private fun loadChunk(level: ServerLevel, pos: BlockPos) {
        level.chunkSource.getChunk(pos.x shr 4, pos.z shr 4, true)
    }

    private fun isExtractionActive(): Boolean {
        val current = controller.state as? GameServerState.InGame ?: return false
        return current.game.modeId == GameModeIds.EXTRACTION
    }

    private fun currentGame() = (controller.state as? GameServerState.InGame)?.game

    private fun currentExtractionPhase(): ExtractionPhase? =
        (controller.state as? GameServerState.InGame)?.extractionState?.phase

    private fun sameSquadId(left: String?, right: String?): Boolean {
        if (left == null || right == null) return false
        return left == right || normalizedSquadId(left) == normalizedSquadId(right)
    }

    private fun normalizedSquadId(value: String): String =
        TeamManager.extractionTeamName(value).removePrefix(TeamManager.EXTRACTION_TEAM_PREFIX)

    private fun participantSnapshot(level: ServerLevel, channel: SvoexActiveChannel): String {
        val players = when (channel.kind) {
            SvoexChannelKind.BOUNTY -> listOfNotNull(controller.server.playerList.getPlayer(channel.actorUuid))
            SvoexChannelKind.REVIVE -> teamPlayers(channel.teamId)
        }
        if (players.isEmpty()) return "none"
        return players.joinToString(prefix = "[", postfix = "]") { player ->
            val sameLevel = player.level() == level
            val dist = if (sameLevel) sqrt(player.distanceToSqr(channel.pos.x + 0.5, channel.pos.y + 0.5, channel.pos.z + 0.5)) else -1.0
            "${player.scoreboardName}{uuid=${player.uuid},alive=${SvoexSpectatorBridge.isPlayerAlive(player)},sameLevel=$sameLevel,dist=${"%.2f".format(dist)},near=${isNear(player, level, channel.pos)},team=${controller.teams.getExtractionSquadId(player)}}"
        }
    }

    private fun channelSummary(channel: SvoexActiveChannel): String =
        "key=${channel.key} kind=${channel.kind} dim=${channel.dimension} pos=${posSummary(channel.pos)} actor=${channel.actorUuid} team=${channel.teamId} owner=${channel.ownerUuid} ownerTeam=${channel.ownerTeamId} ownerName=${channel.ownerShowName} restored=${channel.restored} started=${channel.startedAtGameTime} duration=${channel.durationTicks}"

    private fun playerSummary(player: ServerPlayer): String =
        "${player.scoreboardName}{uuid=${player.uuid},team=${controller.teams.getExtractionSquadId(player)},life=${SvoexPlayerStateStorage.data(player.server).lifeState(player.uuid)},gm=${player.gameMode.gameModeForPlayer},pos=${posSummary(player.blockPosition())}}"

    private fun dogTagSummary(stack: ItemStack): String =
        if (!stack.isDogTag()) "item=${stack.item} count=${stack.count}" else "item=${stack.item} count=${stack.count} ${dogTagDataSummary(DogTagData.from(stack))}"

    private fun dogTagDataSummary(data: DogTagData): String =
        "owner=${data.ownerUuid} ownerName=${data.ownerShowName} team=${data.teamId} allowsRevive=${data.allowsRevive} squadWipe=${data.isSquadWipe}"

    private fun stackSummary(stack: ItemStack): String =
        if (stack.isDogTag()) dogTagSummary(stack) else "item=${stack.item} count=${stack.count}"

    private fun posSummary(pos: BlockPos): String = "${pos.x},${pos.y},${pos.z}"

    private fun ItemStack.isDogTag(): Boolean = item == SvoexContent.DOG_TAG.get()

    private fun ServerPlayer.action(key: String, vararg args: Any) {
        displayClientMessage(Component.translatable(key, *args), true)
    }

    private data class Reject(val key: String, val args: Array<Any> = emptyArray())

    companion object {
        private const val PARTICLE_INTERVAL_TICKS = 5L
        private const val HEARTBEAT_INTERVAL_TICKS = 20L
        private const val DOG_TAG_PICKUP_DELAY_TICKS = 40
        private const val BOUNTY_SCORE = 100
        private const val SQUAD_WIPE_SCORE = 200
    }
}
