package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionDeathCardStatus
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import java.util.UUID

/** Owns SVOEX dog-tag POI interaction rules and channel start validation. */
class SvoexPoiUseCase(
    private val server: MinecraftServer,
    private val logger: Logger,
    private val deathCards: SvoexDeathCardUseCase,
    private val dogTags: SvoexDogTagItemUseCase,
    private val channels: SvoexChannelUseCase,
    private val stateProvider: () -> GameServerState,
) {
    fun handleDogTagPickup(player: ServerPlayer, stack: ItemStack): Boolean {
        val extraction = (stateProvider() as? GameServerState.InGame)?.extractionState ?: return true
        return deathCards.handlePickup(player, stack, extraction)
    }

    fun handlePoiUse(
        player: ServerPlayer,
        blockEntity: ExtractionPoiBlockEntity,
        poiType: ExtractionPoiType,
        hand: InteractionHand,
    ): Boolean {
        val extraction = (stateProvider() as? GameServerState.InGame)?.extractionState
        if (extraction == null) {
            player.sendSystemMessage(Component.literal("[SVOEX] This terminal works only during an extraction match."))
            logger.info("[SVOEX] POI interaction rejected reason=no_active_extraction poiId=${blockEntity.poiId} type=${poiType.id} player=${player.uuid}")
            return true
        }
        val playerStatus = extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (playerStatus != ExtractionPlayerStatus.ALIVE) {
            player.sendSystemMessage(Component.literal("[SVOEX] Eliminated players cannot use extraction terminals."))
            logger.info("[SVOEX] POI interaction rejected reason=player_not_alive status=$playerStatus poiId=${blockEntity.poiId} type=${poiType.id} player=${player.uuid}")
            return true
        }
        val stack = dogTagStackForInteraction(player, hand)
        if (!dogTags.isDogTag(stack)) {
            player.sendSystemMessage(Component.literal("[SVOEX] Hold a dog tag to use this terminal."))
            logger.info("[SVOEX] POI interaction rejected reason=missing_dog_tag poiId=${blockEntity.poiId} type=${poiType.id} player=${player.uuid}")
            return true
        }
        if (dogTags.isFromAnotherMatch(stack)) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag belongs to another operation."))
            logger.info("[SVOEX] Invalid death card rejected reason=another_match player=${player.uuid}")
            return true
        }
        return when (poiType) {
            ExtractionPoiType.REVIVE_BEACON -> handleReviveBeaconUse(player, stack, blockEntity, extraction)
            ExtractionPoiType.BOUNTY_TERMINAL -> handleBountyTerminalUse(player, stack, blockEntity, extraction)
            else -> false
        }
    }

    private fun dogTagStackForInteraction(player: ServerPlayer, hand: InteractionHand): ItemStack {
        val selected = player.getItemInHand(hand)
        val otherHand = if (hand == InteractionHand.MAIN_HAND) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND
        val other = player.getItemInHand(otherHand)
        return dogTags.selectInteractionStack(selected, other)
    }

    private fun handleReviveBeaconUse(
        player: ServerPlayer,
        stack: ItemStack,
        blockEntity: ExtractionPoiBlockEntity,
        extraction: ExtractionMatchState,
    ): Boolean {
        val deathId = dogTags.deathId(stack)
        logger.info("[SVOEX] Revive requested poiId=${blockEntity.poiId} player=${player.uuid} deathId=${deathId ?: "-"}")
        if (!channels.isReviveAllowedInPhase(extraction.phase)) {
            player.sendSystemMessage(Component.literal("[SVOEX] Revive is unavailable during ${extraction.phase}."))
            logger.info("[SVOEX] Revive rejected reason=phase_closed phase=${extraction.phase} poiId=${blockEntity.poiId} player=${player.uuid}")
            return true
        }
        val card = deathId?.let { extraction.deathCards[it] }
        if (card == null || !card.reviveable || card.status != ExtractionDeathCardStatus.DROPPED && card.status != ExtractionDeathCardStatus.CARRIED) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag cannot revive a player."))
            logger.info("[SVOEX] Revive rejected reason=confirmed deathId=${deathId ?: "-"}")
            return true
        }
        val actorSquad = findSquadId(player.uuid, extraction)
        if (actorSquad == null || actorSquad != card.ownerSquadId) {
            player.sendSystemMessage(Component.literal("[SVOEX] Only squadmates can revive this tag."))
            logger.info("[SVOEX] Revive rejected reason=enemy_card deathId=${card.deathId} actor=${player.uuid}")
            return true
        }
        val ownerUuid = card.ownerPlayerUuid?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val owner = ownerUuid?.let { server.playerList.getPlayer(it) }
        if (owner == null) {
            player.sendSystemMessage(Component.literal("[SVOEX] Revived player must be online."))
            logger.info("[SVOEX] Revive rejected reason=offline deathId=${card.deathId}")
            return true
        }
        val ownerStatus = extraction.playerStatuses[owner.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (ownerStatus != ExtractionPlayerStatus.DOWN && ownerStatus != ExtractionPlayerStatus.OFFLINE) {
            player.sendSystemMessage(Component.literal("[SVOEX] This player cannot be revived from state $ownerStatus."))
            logger.info("[SVOEX] Revive rejected reason=invalid_owner_state deathId=${card.deathId} owner=${owner.uuid} status=$ownerStatus")
            return true
        }

        return channels.start(
            action = SvoexChannelAction.REVIVE,
            player = player,
            stack = stack,
            card = card,
            actorSquad = actorSquad,
            ownerUuid = owner.uuid,
            blockEntity = blockEntity,
        )
    }

    private fun handleBountyTerminalUse(
        player: ServerPlayer,
        stack: ItemStack,
        blockEntity: ExtractionPoiBlockEntity,
        extraction: ExtractionMatchState,
    ): Boolean {
        val deathId = dogTags.deathId(stack)
        logger.info("[SVOEX] Bounty requested poiId=${blockEntity.poiId} player=${player.uuid} deathId=${deathId ?: "-"}")
        val card = deathId?.let { extraction.deathCards[it] }
            ?: dogTags.fallbackCard(stack)
        if (card.status == ExtractionDeathCardStatus.CONFIRMED || card.status == ExtractionDeathCardStatus.REVIVED) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is already resolved."))
            logger.info("[SVOEX] Invalid death card rejected reason=resolved deathId=${card.deathId}")
            return true
        }
        val actorSquad = findSquadId(player.uuid, extraction)
        if (actorSquad == null) {
            player.sendSystemMessage(Component.literal("[SVOEX] Only squad members can confirm bounties."))
            return true
        }
        if (card.ownerSquadId != null && card.ownerSquadId == actorSquad) {
            player.sendSystemMessage(Component.literal("[SVOEX] Allied dog tags cannot be confirmed for bounty."))
            logger.info("[SVOEX] Bounty rejected reason=ally_card deathId=${card.deathId} actor=${player.uuid}")
            return true
        }

        val ownerUuid = card.ownerPlayerUuid?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        return channels.start(
            action = SvoexChannelAction.BOUNTY,
            player = player,
            stack = stack,
            card = card,
            actorSquad = actorSquad,
            ownerUuid = ownerUuid,
            blockEntity = blockEntity,
        )
    }

    private fun findSquadId(playerUuid: UUID, extractionState: ExtractionMatchState): String? {
        return extractionState.roster.sides
            .firstOrNull { side -> side.players.any { it.uuid == playerUuid } }
            ?.let { side -> side.squadId ?: side.id }
    }
}
