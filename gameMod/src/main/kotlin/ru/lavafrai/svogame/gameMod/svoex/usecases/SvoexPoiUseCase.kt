package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.ItemStack
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockRef
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionDeathCardStatus
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import java.util.UUID

/** Owns SVOEX dog-tag indexed-block interaction rules and channel start validation. */
class SvoexPoiUseCase(
    private val logger: Logger,
    private val deathCards: SvoexDeathCardUseCase,
    private val dogTags: SvoexDogTagItemUseCase,
    private val channels: SvoexChannelUseCase,
    private val squads: SvoexSquads,
    private val stateProvider: () -> GameServerState,
    private val updateExtractionState: ((ExtractionMatchState) -> ExtractionMatchState) -> Unit,
) {
    fun handleDogTagPickup(player: ServerPlayer, stack: ItemStack): Boolean {
        val extraction = (stateProvider() as? GameServerState.InGame)?.extractionState ?: return true
        val result = deathCards.handlePickup(player, stack, extraction)
        if (result) {
            dogTags.deathId(stack)?.let { deathId ->
                updateExtractionState { current ->
                    val card = current.deathCards[deathId] ?: return@updateExtractionState current
                    current.copy(deathCards = current.deathCards + (deathId to card.copy(touched = true)))
                }
            }
        }
        return result
    }

    fun handleIndexedBlockUse(
        player: ServerPlayer,
        blockRef: SvoexIndexedBlockRef,
        hand: InteractionHand,
    ): Boolean {
        val extraction = (stateProvider() as? GameServerState.InGame)?.extractionState
        if (extraction == null) {
            player.sendSystemMessage(Component.literal("[SVOEX] This terminal works only during an extraction match."))
            logger.info("[SVOEX] POI interaction rejected reason=no_active_extraction blockId=${blockRef.id} type=${blockRef.type.id} player=${player.uuid}")
            return true
        }
        if (!squads.isAlive(player, extraction)) {
            player.sendSystemMessage(Component.literal("[SVOEX] Eliminated players cannot use extraction terminals."))
            logger.info("[SVOEX] POI interaction rejected reason=player_not_alive blockId=${blockRef.id} type=${blockRef.type.id} player=${player.uuid}")
            return true
        }
        val stack = dogTagStackForInteraction(player, hand)
        if (!dogTags.isDogTag(stack)) {
            player.sendSystemMessage(Component.literal("[SVOEX] Hold a dog tag to use this terminal."))
            logger.info("[SVOEX] POI interaction rejected reason=missing_dog_tag blockId=${blockRef.id} type=${blockRef.type.id} player=${player.uuid}")
            return true
        }
        if (dogTags.isFromAnotherMatch(stack)) {
            stack.shrink(1)
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag belongs to another operation."))
            logger.info("[SVOEX] Invalid death card rejected reason=another_match player=${player.uuid}")
            return true
        }
        return when (blockRef.type) {
            SvoexIndexedBlockType.REVIVE_BEACON -> handleReviveBeaconUse(player, stack, blockRef, extraction)
            SvoexIndexedBlockType.BOUNTY_TERMINAL -> handleBountyTerminalUse(player, stack, blockRef, extraction)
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
        blockRef: SvoexIndexedBlockRef,
        extraction: ExtractionMatchState,
    ): Boolean {
        val deathId = dogTags.deathId(stack)
        logger.info("[SVOEX] Revive requested blockId=${blockRef.id} player=${player.uuid} deathId=${deathId ?: "-"}")
        if (deathId == null) {
            stack.shrink(1)
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is missing death data."))
            logger.info("[SVOEX] Revive rejected reason=malformed blockId=${blockRef.id} player=${player.uuid}")
            return true
        }
        if (!channels.isReviveAllowedInPhase(extraction.phase)) {
            player.sendSystemMessage(Component.literal("[SVOEX] Revive is unavailable during ${extraction.phase}."))
            logger.info("[SVOEX] Revive rejected reason=phase_closed phase=${extraction.phase} blockId=${blockRef.id} player=${player.uuid}")
            return true
        }
        val card = extraction.deathCards[deathId]
        val tagData = dogTags.readData(stack)
        if (card == null || tagData == null || !tagData.reviveable || card.status != ExtractionDeathCardStatus.UNRESOLVED) {
            stack.shrink(1)
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag cannot revive a player."))
            logger.info("[SVOEX] Revive rejected reason=confirmed deathId=$deathId")
            return true
        }
        val actorSquad = squads.squadIdOf(player, extraction)
        if (actorSquad == null || actorSquad != card.ownerSquadId) {
            player.sendSystemMessage(Component.literal("[SVOEX] Only squadmates can revive this tag."))
            logger.info("[SVOEX] Revive rejected reason=enemy_card deathId=${card.deathId} actor=${player.uuid}")
            return true
        }
        val ownerUuid = card.ownerPlayerUuid?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        if (ownerUuid == null) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag has no valid owner."))
            logger.info("[SVOEX] Revive rejected reason=invalid_owner deathId=${card.deathId}")
            return true
        }
        val ownerStatus = squads.playerStatusOf(ownerUuid, extraction)
        if (ownerStatus != ExtractionPlayerStatus.DOWN && ownerStatus != ExtractionPlayerStatus.OFFLINE) {
            player.sendSystemMessage(Component.literal("[SVOEX] This player cannot be revived from state $ownerStatus."))
            logger.info("[SVOEX] Revive rejected reason=invalid_owner_state deathId=${card.deathId} owner=$ownerUuid status=$ownerStatus")
            return true
        }

        return channels.start(
            action = SvoexChannelAction.REVIVE,
            player = player,
            stack = stack,
            card = card,
            dogTagData = tagData,
            actorSquad = actorSquad,
            ownerUuid = ownerUuid,
            blockRef = blockRef,
        )
    }

    private fun handleBountyTerminalUse(
        player: ServerPlayer,
        stack: ItemStack,
        blockRef: SvoexIndexedBlockRef,
        extraction: ExtractionMatchState,
    ): Boolean {
        val deathId = dogTags.deathId(stack)
        logger.info("[SVOEX] Bounty requested blockId=${blockRef.id} player=${player.uuid} deathId=${deathId ?: "-"}")
        val card = deathId?.let { extraction.deathCards[it] }
        if (card == null) {
            stack.shrink(1)
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is not registered in the current operation."))
            logger.info("[SVOEX] Bounty rejected reason=unknown_death_card deathId=${deathId ?: "-"} actor=${player.uuid}")
            return true
        }
        if (card.status == ExtractionDeathCardStatus.CONFIRMED || card.status == ExtractionDeathCardStatus.REVIVED) {
            stack.shrink(1)
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is already resolved."))
            logger.info("[SVOEX] Invalid death card rejected reason=resolved deathId=${card.deathId}")
            return true
        }
        val actorSquad = squads.squadIdOf(player, extraction)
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
        val tagData = dogTags.readData(stack) ?: run {
            stack.shrink(1)
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is missing data."))
            logger.info("[SVOEX] Bounty rejected reason=malformed deathId=${card.deathId} actor=${player.uuid}")
            return true
        }
        return channels.start(
            action = SvoexChannelAction.BOUNTY,
            player = player,
            stack = stack,
            card = card,
            dogTagData = tagData,
            actorSquad = actorSquad,
            ownerUuid = ownerUuid,
            blockRef = blockRef,
        )
    }

}
