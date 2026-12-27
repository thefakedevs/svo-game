package ru.lavafrai.svogame.gameMod.svoex.indexed

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.VoxelShape
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlockProvider
import ru.lavafrai.svogame.gameMod.svoex.block.SvoexHorizontalBlockSupport
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlocks

class SvoexIndexedBlock(
    val indexedType: SvoexIndexedBlockType,
) : Block(PROPERTIES), IndexedBlockProvider {
    override val indexedBlockType: String = indexedType.id

    init {
        registerDefaultState(stateDefinition.any().setValue(SvoexHorizontalBlockSupport.FACING, Direction.NORTH))
    }

    override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
        builder.add(SvoexHorizontalBlockSupport.FACING)
    }

    override fun getStateForPlacement(context: BlockPlaceContext): BlockState =
        SvoexHorizontalBlockSupport.placementState(defaultBlockState(), context)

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

    override fun getShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape =
        SvoexHorizontalBlockSupport.rotatedShape(SHAPE, state)

    override fun getCollisionShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape =
        SvoexHorizontalBlockSupport.rotatedShape(SHAPE, state)

    companion object {
        val PROPERTIES: BlockBehaviour.Properties = BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK)
            .strength(3.0f, 9.0f)
            .noOcclusion()
        private val SHAPE: VoxelShape = Block.box(0.0, 0.0, 0.0, 16.0, 16.0, 16.0)
    }
}
