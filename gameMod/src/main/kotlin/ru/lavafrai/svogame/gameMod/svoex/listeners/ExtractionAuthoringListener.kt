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
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.gameMod.svoex.loot.ExtractionLootService
import ru.lavafrai.svogame.gameMod.svoex.api.SvoexGameAccess
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionAuthoringRuntime
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlock
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.svoex.authoring.ReinforcedBlock

class ExtractionAuthoringListener(
    private val controller: SvoexGameAccess,
) {
    private var tickCounter = 0

    @SubscribeEvent
    fun onPlayerLogout(event: PlayerEvent.PlayerLoggedOutEvent) {
        ExtractionAuthoringRuntime.clearPreview(event.entity.uuid)
    }

    @SubscribeEvent
    fun onBlockBreak(event: BlockEvent.BreakEvent) {
        val state = controller.state
        if (state !is GameServerState.InGame) return
        if (state.extractionState == null) return

        val block = event.state.block
        val poiBlock = block as? ExtractionPoiBlock
        if (poiBlock != null && poiBlock.poiType == ExtractionPoiType.LOOT_CONTAINER) {
            breakLootContainer(event, state)
            return
        }

        if (poiBlock != null && poiBlock.poiType != ExtractionPoiType.LOOT_CONTAINER) {
            event.isCanceled = true
            event.player.sendSystemMessage(Component.literal("[SVOEX] Protected POI cannot be destroyed during match."))
            return
        }

        if (block is ReinforcedBlock && !event.player.abilities.instabuild) {
            event.isCanceled = true
            event.player.sendSystemMessage(Component.literal("[SVOEX] Reinforced block cannot be destroyed during match."))
        }
    }

    private fun breakLootContainer(event: BlockEvent.BreakEvent, state: GameServerState.InGame) {
        val level = event.player.level() as? ServerLevel ?: return
        val blockEntity = level.getBlockEntity(event.pos) as? ExtractionPoiBlockEntity ?: return
        val generatedBeforeDrop = blockEntity.lootGenerated
        ExtractionLootService.generateForContainer(blockEntity, state.extractionState?.matchSeed ?: 0L)
        Containers.dropContents(level, event.pos, blockEntity)
        blockEntity.clearContent()
        blockEntity.containerDestroyed = true
        blockEntity.setChanged()
        level.setBlock(event.pos, Blocks.AIR.defaultBlockState(), 3)
        event.isCanceled = true
        LogUtils.getLogger().info(
            "[SVOEX] Container destroyed poiId=${blockEntity.poiId} generatedBeforeDrop=$generatedBeforeDrop"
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
            .filter { ExtractionAuthoringRuntime.isPreviewEnabled(it.uuid) }
            .forEach(::previewFor)
    }

    private fun previewFor(player: ServerPlayer) {
        val level = player.serverLevel()
        val nearby = ExtractionAuthoringRuntime.loadedPois()
            .filter { it.level === level }
            .filter { it.blockPos.distSqr(player.blockPosition()) <= PREVIEW_RADIUS_SQ }
            .sortedBy { it.blockPos.distSqr(player.blockPosition()) }

        nearby.take(32).forEach { poi ->
            val pos = poi.blockPos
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
            "[SVOEX] ${nearest.poiType} ${nearest.poiId} preset=${nearest.preset ?: "-"} loaded=${nearby.size}"
        } else {
            "[SVOEX] Preview enabled: no loaded POI nearby"
        }
        player.displayClientMessage(Component.literal(text), true)
    }

    private val PREVIEW_RADIUS = 48.0
    private val PREVIEW_RADIUS_SQ = PREVIEW_RADIUS * PREVIEW_RADIUS
}
