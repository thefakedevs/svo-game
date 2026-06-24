package ru.lavafrai.svogame.gameMod.svoex.authoring

import com.mojang.logging.LogUtils
import net.minecraft.core.BlockPos
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.BaseEntityBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.RenderShape
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.VoxelShape

class ExtractionPoiBlock(
    val poiType: ExtractionPoiType,
) : BaseEntityBlock(PROPERTIES) {
    override fun newBlockEntity(pos: BlockPos, state: BlockState): BlockEntity {
        return ExtractionPoiBlockEntity(pos, state)
    }

    override fun getRenderShape(state: BlockState): RenderShape = RenderShape.MODEL

    override fun use(
        state: BlockState,
        level: Level,
        pos: BlockPos,
        player: Player,
        hand: InteractionHand,
        hit: BlockHitResult,
    ): InteractionResult {
        if (level.isClientSide) return InteractionResult.SUCCESS

        val blockEntity = level.getBlockEntity(pos) as? ExtractionPoiBlockEntity ?: return InteractionResult.PASS
        if (blockEntity.poiType != poiType.id) {
            LogUtils.getLogger().info(
                "[SVOEX] POI block entity type synchronized poiId=${blockEntity.poiId} old=${blockEntity.poiType} new=${poiType.id} pos=${pos.x},${pos.y},${pos.z}"
            )
            blockEntity.poiType = poiType.id
            blockEntity.preset = blockEntity.preset ?: poiType.defaultPreset
            blockEntity.setChanged()
        }

        // Runtime interactions are handled by SvoexPoiInteractionListener, which
        // receives the match dependency during bootstrap. Blocks stay content-only.
        return InteractionResult.PASS
    }

    override fun setPlacedBy(
        level: Level,
        pos: BlockPos,
        state: BlockState,
        placer: net.minecraft.world.entity.LivingEntity?,
        stack: net.minecraft.world.item.ItemStack,
    ) {
        super.setPlacedBy(level, pos, state, placer, stack)
        val blockEntity = level.getBlockEntity(pos) as? ExtractionPoiBlockEntity ?: return
        val preset = stack.tag?.getString("svoexPreset")?.ifBlank { null }
        blockEntity.ensureDefaults(poiType, preset)
        LogUtils.getLogger().info(
            "[SVOEX] POI placed type=${poiType.id} poiId=${blockEntity.poiId} preset=${blockEntity.preset ?: "-"} pos=${pos.x},${pos.y},${pos.z}"
        )
    }

    override fun getShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape {
        return SHAPE
    }

    override fun getCollisionShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape {
        return SHAPE
    }

    companion object {
        val PROPERTIES: BlockBehaviour.Properties = BlockBehaviour.Properties.copy(Blocks.IRON_BLOCK)
            .strength(3.0f, 9.0f)
            .noOcclusion()
        private val SHAPE: VoxelShape = Block.box(1.0, 0.0, 1.0, 15.0, 14.0, 15.0)
    }
}
