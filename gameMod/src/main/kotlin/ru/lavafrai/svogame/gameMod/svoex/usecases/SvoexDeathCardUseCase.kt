package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionDeathCardState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionDeathCardStatus
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus
import java.util.UUID

/** Owns SVOEX death-card and dog-tag rules. */
class SvoexDeathCardUseCase(
    private val server: MinecraftServer,
    private val logger: Logger,
    private val dogTags: SvoexDogTagItemUseCase,
    private val activeChannelDeathIds: () -> Set<String>,
    private val updateExtractionState: ((ExtractionMatchState) -> ExtractionMatchState) -> Unit,
) {
    fun create(playerUuid: UUID, extraction: ExtractionMatchState, offline: Boolean): ExtractionDeathCardState {
        val playerKey = playerUuid.toString()
        val squadId = squadIdOf(playerUuid, extraction)
        val squadMemberUuids = extraction.roster.sides
            .firstOrNull { side -> side.players.any { it.uuid == playerUuid } }
            ?.players
            ?.map { it.uuid.toString() }
            ?: emptyList()
        val livingSquadmates = squadMemberUuids.count { uuid ->
            uuid != playerKey && (extraction.playerStatuses[uuid] ?: ExtractionPlayerStatus.ALIVE) == ExtractionPlayerStatus.ALIVE
        }
        val kind = when {
            livingSquadmates == 0 -> "squad_wipe"
            offline -> "offline"
            else -> "player"
        }
        return ExtractionDeathCardState(
            deathId = UUID.randomUUID().toString(),
            ownerPlayerUuid = playerKey,
            ownerSquadId = squadId,
            kind = kind,
            scoreValue = if (kind == "squad_wipe") 3 else 1,
            reviveable = kind == "player" || kind == "offline",
        )
    }

    fun dropDogTag(level: ServerLevel, x: Double, y: Double, z: Double, stack: ItemStack) {
        val entity = ItemEntity(level, x, y + 0.35, z, stack)
        entity.setDefaultPickUpDelay()
        level.addFreshEntity(entity)
    }

    fun markCarrierCardsDropped(
        extraction: ExtractionMatchState,
        carrierUuid: String,
    ): Map<String, ExtractionDeathCardState> {
        return extraction.deathCards
            .filterValues { it.status == ExtractionDeathCardStatus.CARRIED && it.carrierUuid == carrierUuid }
            .mapValues { (deathId, card) ->
                logger.info("[SVOEX] Death card dropped by carrier deathId=$deathId carrier=$carrierUuid")
                card.copy(status = ExtractionDeathCardStatus.DROPPED, carrierUuid = null)
            }
    }

    fun dropCarriedDogTagsFromInventory(player: ServerPlayer) {
        for (slot in 0 until player.inventory.containerSize) {
            val stack = player.inventory.getItem(slot)
            if (!dogTags.isDogTag(stack)) continue
            val copy = stack.copy()
            player.inventory.setItem(slot, ItemStack.EMPTY)
            dropDogTag(player.serverLevel(), player.x, player.y, player.z, copy)
        }
    }

    fun handlePickup(player: ServerPlayer, stack: ItemStack, extraction: ExtractionMatchState): Boolean {
        if (!dogTags.isDogTag(stack)) return true
        if (dogTags.isFromAnotherMatch(stack)) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag belongs to another operation."))
            logger.info("[SVOEX] Dog tag pickup rejected reason=another_match player=${player.uuid}")
            return false
        }
        val playerStatus = extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (playerStatus != ExtractionPlayerStatus.ALIVE) {
            player.sendSystemMessage(Component.literal("[SVOEX] Eliminated players cannot pick up dog tags."))
            logger.info("[SVOEX] Dog tag pickup rejected reason=player_not_alive player=${player.uuid} status=$playerStatus")
            return false
        }
        val deathId = dogTags.deathId(stack) ?: return true
        val card = effectiveCard(extraction, deathId)
        if (card.status == ExtractionDeathCardStatus.CONFIRMED || card.status == ExtractionDeathCardStatus.REVIVED) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is already resolved."))
            logger.info("[SVOEX] Dog tag pickup rejected reason=resolved deathId=$deathId player=${player.uuid}")
            return false
        }
        if (card.status == ExtractionDeathCardStatus.CARRIED && card.carrierUuid != null && card.carrierUuid != player.uuid.toString()) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is already carried by another player."))
            logger.info("[SVOEX] Dog tag pickup rejected reason=carried_by_other deathId=$deathId player=${player.uuid} carrier=${card.carrierUuid}")
            return false
        }
        updateExtractionState { current ->
            current.copy(
                deathCards = current.deathCards + (deathId to card.copy(
                    status = ExtractionDeathCardStatus.CARRIED,
                    carrierUuid = player.uuid.toString(),
                ))
            )
        }
        logger.info("[SVOEX] Death card picked up deathId=$deathId carrier=${player.uuid}")
        return true
    }

    fun effectiveCard(extraction: ExtractionMatchState, deathId: String): ExtractionDeathCardState {
        val card = extraction.deathCards[deathId] ?: return ExtractionDeathCardState(
            deathId = deathId,
            kind = "unknown",
            reviveable = false,
        )
        if (card.status != ExtractionDeathCardStatus.CARRIED || card.carrierUuid == null) return card
        if (deathId in activeChannelDeathIds()) return card
        if (isPresentInCarrierInventory(card)) return card

        val dropped = card.copy(status = ExtractionDeathCardStatus.DROPPED, carrierUuid = null)
        updateExtractionState { current ->
            current.copy(deathCards = current.deathCards + (deathId to dropped))
        }
        logger.info("[SVOEX] Death card stale carrier cleared deathId=$deathId previousCarrier=${card.carrierUuid}")
        return dropped
    }

    private fun isPresentInCarrierInventory(card: ExtractionDeathCardState): Boolean {
        val carrierUuid = card.carrierUuid
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return false
        val carrier = server.playerList.getPlayer(carrierUuid) ?: return false
        for (slot in 0 until carrier.inventory.containerSize) {
            val stack = carrier.inventory.getItem(slot)
            if (!dogTags.isDogTag(stack)) continue
            if (dogTags.deathId(stack) == card.deathId) return true
        }
        return false
    }

    private fun squadIdOf(playerUuid: UUID, extraction: ExtractionMatchState): String? {
        return extraction.roster.sides
            .firstOrNull { side -> side.players.any { it.uuid == playerUuid } }
            ?.let { side -> side.squadId ?: side.id }
    }

    private fun customModelData(kind: String): Int? {
        return when (kind) {
            "offline" -> DOG_TAG_OFFLINE_CUSTOM_MODEL_DATA
            "squad_wipe" -> DOG_TAG_SQUAD_WIPE_CUSTOM_MODEL_DATA
            "unknown" -> DOG_TAG_UNKNOWN_CUSTOM_MODEL_DATA
            else -> null
        }
    }

    companion object {
        private const val DOG_TAG_OFFLINE_CUSTOM_MODEL_DATA = 1100
        private const val DOG_TAG_SQUAD_WIPE_CUSTOM_MODEL_DATA = 1200
        private const val DOG_TAG_UNKNOWN_CUSTOM_MODEL_DATA = 1300
    }
}
