package ru.lavafrai.svogame.gameMod.svoex.listeners

import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import com.mojang.logging.LogUtils
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.event.entity.player.PlayerInteractEvent
import net.minecraftforge.event.level.BlockEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.svoex.api.SvoexGameAccess
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlock
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.svoex.loot.ExtractionLootService
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState

/** The only Forge adapter for SVOEX POI content. */
class SvoexPoiInteractionListener(
    private val controller: SvoexGameAccess,
) {
    private val logger = LogUtils.getLogger()

    @SubscribeEvent
    fun onRightClick(event: PlayerInteractEvent.RightClickBlock) {
        val player = event.entity as? ServerPlayer ?: return
        val level = event.level as? ServerLevel ?: return
        val block = level.getBlockState(event.pos).block as? ExtractionPoiBlock ?: return
        val blockEntity = level.getBlockEntity(event.pos) as? ExtractionPoiBlockEntity ?: return
        val poiType = ExtractionPoiType.fromId(block.poiType.id) ?: return

        when (poiType) {
            ExtractionPoiType.REVIVE_BEACON,
            ExtractionPoiType.BOUNTY_TERMINAL,
            -> if (controller.handleExtractionPoiUse(player, blockEntity, poiType, event.hand)) {
                event.isCanceled = true
            }

            ExtractionPoiType.LOOT_CONTAINER -> openLootContainer(player, blockEntity, event)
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

    @SubscribeEvent
    fun onPoiPlaced(event: BlockEvent.EntityPlaceEvent) {
        val level = event.level as? ServerLevel ?: return
        val block = event.placedBlock.block as? ExtractionPoiBlock ?: return
        val blockEntity = level.getBlockEntity(event.pos) as? ExtractionPoiBlockEntity ?: return
        if (block.poiType.id == blockEntity.poiType) controller.onRuntimeExtractionPoiPlaced(blockEntity)
    }

    private fun openLootContainer(
        player: ServerPlayer,
        blockEntity: ExtractionPoiBlockEntity,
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
        logger.info("[SVOEX] Container opened poiId=${blockEntity.poiId} lootTable=${result.lootTableId ?: "-"} generatedNow=${result.generatedNow}")
    }
}
