package ru.lavafrai.svogame.gameMod.svoex.geo

import net.minecraft.core.BlockPos
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.BaseEntityBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.RenderShape
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.VoxelShape
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlockProvider
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlocks
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType

class SvoexGeoIndexedBlock(
    val indexedType: SvoexIndexedBlockType,
) : BaseEntityBlock(PROPERTIES), IndexedBlockProvider {
    override val indexedBlockType: String = indexedType.id

    override fun newBlockEntity(pos: BlockPos, state: BlockState): BlockEntity = SvoexGeoBlockEntity(pos, state)

    override fun getRenderShape(state: BlockState): RenderShape = RenderShape.ENTITYBLOCK_ANIMATED

    override fun onPlace(state: BlockState, level: Level, pos: BlockPos, oldState: BlockState, isMoving: Boolean) {
        super.onPlace(state, level, pos, oldState, isMoving)
        IndexedBlocks.recordPresent(level, pos, state.block)
    }

    override fun onRemove(state: BlockState, level: Level, pos: BlockPos, newState: BlockState, isMoving: Boolean) {
        if (state.block != newState.block) {
            IndexedBlocks.recordRemoved(level, pos, state.block)
        }
        super.onRemove(state, level, pos, newState, isMoving)
    }

    override fun getShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape = SHAPE

    override fun getCollisionShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape = SHAPE

    companion object {
        val PROPERTIES: BlockBehaviour.Properties = BlockBehaviour.Properties.copy(Blocks.IRON_BLOCK)
            .strength(3.0f, 9.0f)
            .noOcclusion()
        private val SHAPE: VoxelShape = Block.box(1.0, 0.0, 1.0, 15.0, 14.0, 15.0)
    }
}
