package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.svoex.kit.ExtractionKitService
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState

/** Owns SVOEX kit, revive-kit and mandatory item delivery rules. */
class SvoexKitUseCase(
    private val config: ServerConfig,
    private val logger: Logger,
    private val operationMaps: SvoexOperationMapUseCase,
    private val updateExtractionState: ((ExtractionMatchState) -> ExtractionMatchState) -> Unit,
) {
    fun giveStartKitIfNeeded(player: ServerPlayer, extractionState: ExtractionMatchState) {
        val key = player.uuid.toString()
        if (key in extractionState.issuedStartKits) {
            operationMaps.refreshForPlayer(player, extractionState)
            return
        }

        val kitId = config.extraction.startKitId
        val kitApplied = ExtractionKitService.applyKit(player, kitId, clearInventory = true)
        if (!kitApplied) {
            giveFallbackStartKit(player)
        }
        val squadId = findSquadId(player, extractionState)
        val knownPois = if (squadId != null) {
            extractionState.squadKnowledge[squadId] ?: operationMaps.initialKnowledge(extractionState)
        } else {
            emptySet()
        }
        giveMandatoryItem(player, operationMaps.createStack(player, squadId, knownPois, extractionState))
        logger.info("[SVOEX] Start kit given player=${player.uuid} kitId=${if (kitApplied) kitId else "local_fallback_start"}")
        logger.info("[SVOEX] Operation map given player=${player.uuid} squad=${squadId ?: "-"} knownPois=${knownPois.size}")

        updateExtractionState { current ->
            val updatedKnowledge = if (squadId != null) {
                current.squadKnowledge + (squadId to ((current.squadKnowledge[squadId] ?: emptySet()) + knownPois))
            } else {
                current.squadKnowledge
            }
            current.copy(
                issuedStartKits = current.issuedStartKits + key,
                squadKnowledge = updatedKnowledge,
            )
        }
    }

    fun giveReviveKit(player: ServerPlayer, extractionState: ExtractionMatchState) {
        val kitId = config.extraction.reviveKitId
        val kitApplied = ExtractionKitService.applyKit(player, kitId, clearInventory = true)
        if (!kitApplied) {
            player.inventory.clearContent()
            player.inventory.add(ItemStack(Items.STONE_SWORD))
            player.inventory.add(ItemStack(Items.BREAD, 4))
            player.inventory.setChanged()
        }
        val squadId = findSquadId(player, extractionState)
        val knownPois = squadId?.let { extractionState.squadKnowledge[it] ?: operationMaps.initialKnowledge(extractionState) } ?: emptySet()
        giveMandatoryItem(player, operationMaps.createStack(player, squadId, knownPois, extractionState))
        logger.info("[SVOEX] Revive kit given player=${player.uuid} kitId=${if (kitApplied) kitId else "local_fallback_revive"}")
    }

    private fun giveFallbackStartKit(player: ServerPlayer) {
        player.inventory.clearContent()
        val startWeapon = ItemStack(Items.IRON_SWORD)
        startWeapon.setHoverName(Component.literal("SVOEX Start Kit"))
        player.inventory.add(startWeapon)
        player.inventory.add(ItemStack(Items.BREAD, 8))
        player.inventory.add(ItemStack(Items.ARROW, 16))
        player.inventory.setChanged()
    }

    fun giveMandatoryItem(player: ServerPlayer, stack: ItemStack) {
        if (player.inventory.add(stack)) return
        val slot = player.inventory.selected
        val displaced = player.inventory.getItem(slot).copy()
        player.inventory.setItem(slot, stack.copy())
        if (!displaced.isEmpty) {
            player.drop(displaced, false)
            logger.info("[SVOEX] Mandatory item displaced hotbar slot=$slot player=${player.uuid} displaced=${displaced.item}")
        }
        player.inventory.setChanged()
    }

    private fun findSquadId(player: ServerPlayer, extractionState: ExtractionMatchState): String? {
        return extractionState.roster.sides
            .firstOrNull { side -> side.players.any { it.uuid == player.uuid } }
            ?.let { side -> side.squadId ?: side.id }
    }
}
