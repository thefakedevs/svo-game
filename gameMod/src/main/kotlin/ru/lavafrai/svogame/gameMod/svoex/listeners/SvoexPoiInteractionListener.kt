package ru.lavafrai.svogame.gameMod.svoex.listeners

import com.mojang.logging.LogUtils
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.event.entity.player.PlayerInteractEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.svoex.api.SvoexGameAccess
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockRef
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType
import ru.lavafrai.svogame.gameMod.svoex.loot.ExtractionLootService
import ru.lavafrai.svogame.gameMod.svoex.loot.LootContainerBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState

/** Forge adapter for SVOEX indexed world blocks. */
class SvoexPoiInteractionListener(
    private val controller: SvoexGameAccess,
) {
    private val logger = LogUtils.getLogger()

    @SubscribeEvent
    fun onRightClick(event: PlayerInteractEvent.RightClickBlock) {
        val player = event.entity as? ServerPlayer ?: return
        val level = event.level as? ServerLevel ?: return
        val block = level.getBlockState(event.pos).block
        val indexedType = SvoexIndexedBlockType.fromBlock(block) ?: return

        when (indexedType) {
            SvoexIndexedBlockType.REVIVE_BEACON,
            SvoexIndexedBlockType.BOUNTY_TERMINAL,
            -> if (controller.handleExtractionIndexedBlockUse(player, SvoexIndexedBlockRef.of(level, event.pos, indexedType), event.hand)) {
                event.isCanceled = true
            }

            SvoexIndexedBlockType.LOOT_CONTAINER -> {
                val blockEntity = level.getBlockEntity(event.pos) as? LootContainerBlockEntity ?: return
                openLootContainer(player, blockEntity, event)
            }
            else -> Unit
        }
    }

    @SubscribeEvent
    fun onIntelUse(event: PlayerInteractEvent.RightClickItem) {
        val player = event.entity as? ServerPlayer ?: return
        val stack = event.itemStack
        if (stack.item != SvoexContent.INTEL_MAP_FRAGMENT.get()) return
        if (!controller.useExtractionIntel(player, stack)) return
        if (!player.abilities.instabuild) stack.shrink(1)
        event.isCanceled = true
    }

    private fun openLootContainer(
        player: ServerPlayer,
        blockEntity: LootContainerBlockEntity,
        event: PlayerInteractEvent.RightClickBlock,
    ) {
        if (blockEntity.containerDestroyed) {
            player.sendSystemMessage(Component.literal("[SVOEX] Container is already destroyed."))
            event.isCanceled = true
            return
        }
        val matchSeed = (controller.state as? ru.lavafrai.svogame.gameMod.shared.data.GameServerState.InGame)
            ?.extractionState?.matchSeed ?: 0L
        val result = ExtractionLootService.generateForContainer(blockEntity, matchSeed)
        player.openMenu(blockEntity)
        event.isCanceled = true
        logger.info("[SVOEX] Container opened lootTable=" + (result.lootTableId ?: "-") + " generatedNow=" + result.generatedNow)
    }
}
