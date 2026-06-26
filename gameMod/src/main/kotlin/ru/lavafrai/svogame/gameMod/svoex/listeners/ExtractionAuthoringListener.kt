package ru.lavafrai.svogame.gameMod.svoex.listeners

import com.mojang.logging.LogUtils
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.Containers
import net.minecraft.world.level.block.Blocks
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.event.level.BlockEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.api.SvoexGameAccess
import ru.lavafrai.svogame.gameMod.svoex.authoring.ReinforcedBlock
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlockPreviewRuntime
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlocks
import ru.lavafrai.svogame.gameMod.svoex.loot.ExtractionLootService
import ru.lavafrai.svogame.gameMod.svoex.loot.LootContainerBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState

class ExtractionAuthoringListener(
    private val controller: SvoexGameAccess,
) {
    private var tickCounter = 0

    @SubscribeEvent
    fun onPlayerLogout(event: PlayerEvent.PlayerLoggedOutEvent) {
        IndexedBlockPreviewRuntime.clearPreview(event.entity.uuid)
    }

    @SubscribeEvent
    fun onBlockBreak(event: BlockEvent.BreakEvent) {
        val state = controller.state
        if (state !is GameServerState.InGame) return
        if (state.extractionState == null) return

        val block = event.state.block
        val indexedType = SvoexIndexedBlockType.fromBlock(block)
        if (indexedType == SvoexIndexedBlockType.LOOT_CONTAINER) {
            breakLootContainer(event, state)
            return
        }

        if (indexedType != null) {
            event.isCanceled = true
            event.player.sendSystemMessage(Component.literal("[SVOEX] Protected indexed block cannot be destroyed during match."))
            return
        }

        if (block is ReinforcedBlock && !event.player.abilities.instabuild) {
            event.isCanceled = true
            event.player.sendSystemMessage(Component.literal("[SVOEX] Reinforced block cannot be destroyed during match."))
        }
    }

    private fun breakLootContainer(event: BlockEvent.BreakEvent, state: GameServerState.InGame) {
        val level = event.player.level() as? ServerLevel ?: return
        val blockEntity = level.getBlockEntity(event.pos) as? LootContainerBlockEntity ?: return
        val generatedBeforeDrop = blockEntity.lootGenerated
        ExtractionLootService.generateForContainer(blockEntity, state.extractionState?.matchSeed ?: 0L)
        Containers.dropContents(level, event.pos, blockEntity)
        blockEntity.clearContent()
        blockEntity.containerDestroyed = true
        blockEntity.setChanged()
        level.setBlock(event.pos, Blocks.AIR.defaultBlockState(), 3)
        event.isCanceled = true
        LogUtils.getLogger().info(
            "[SVOEX] Container destroyed lootTableId=" + blockEntity.lootTableId + " generatedBeforeDrop=" + generatedBeforeDrop
        )
    }

    @SubscribeEvent
    fun onServerTick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        tickCounter++
        if (tickCounter % 20 != 0) return

        val authoringActive = controller.state is GameServerState.EditingMap ||
            (controller.isExtractionActive() && controller.isSingleplayerDevelopment())
        if (!authoringActive) return

        val server = controller.server
        server.playerList.players
            .filter { IndexedBlockPreviewRuntime.isPreviewEnabled(it.uuid) }
            .forEach(::previewFor)
    }

    private fun previewFor(player: ServerPlayer) {
        val level = player.serverLevel()
        val dimension = IndexedBlocks.dimensionId(level)
        val nearby = IndexedBlocks.entries(player.server)
            .filter { it.dimension == dimension }
            .filter { it.pos.distSqr(player.blockPosition()) <= PREVIEW_RADIUS_SQ }
            .sortedBy { it.pos.distSqr(player.blockPosition()) }

        nearby.take(32).forEach { entry ->
            val pos = entry.pos
            level.sendParticles(
                player,
                ParticleTypes.HAPPY_VILLAGER,
                true,
                pos.x + 0.5,
                pos.y + 1.25,
                pos.z + 0.5,
                2,
                0.2,
                0.2,
                0.2,
                0.0,
            )
        }

        val nearest = nearby.firstOrNull()
        val text = if (nearest != null) {
            val indexedId = IndexedBlocks.indexedId(nearest.type, nearest.dimension, nearest.pos)
            "[SVOEX] " + nearest.type + " " + indexedId + " loaded=" + nearby.size
        } else {
            "[SVOEX] Preview enabled: no indexed blocks nearby"
        }
        player.displayClientMessage(Component.literal(text), true)
    }

    private val PREVIEW_RADIUS = 48.0
    private val PREVIEW_RADIUS_SQ = PREVIEW_RADIUS * PREVIEW_RADIUS
}
