package ru.lavafrai.svogame.gameMod.svoex.geo

import com.mojang.serialization.Codec
import com.mojang.serialization.MapCodec
import com.mojang.serialization.codecs.RecordCodecBuilder
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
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
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.VoxelShape
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlockProvider
import ru.lavafrai.svogame.gameMod.svoex.block.SvoexHorizontalBlockSupport
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlocks
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType

class SvoexGeoIndexedBlock(
    val indexedType: SvoexIndexedBlockType,
    properties: BlockBehaviour.Properties = PROPERTIES,
) : BaseEntityBlock(properties), IndexedBlockProvider {
    override fun codec(): MapCodec<SvoexGeoIndexedBlock> = CODEC

    override val indexedBlockType: String = indexedType.id
    private val northShape: VoxelShape = when (indexedType) {
        SvoexIndexedBlockType.REVIVE_BEACON -> REVIVE_BEACON_SHAPE
        SvoexIndexedBlockType.BOUNTY_TERMINAL -> BOUNTY_TERMINAL_SHAPE
        else -> FULL_BLOCK_SHAPE
    }

    init {
        registerDefaultState(stateDefinition.any().setValue(SvoexHorizontalBlockSupport.FACING, Direction.NORTH))
    }

    override fun newBlockEntity(pos: BlockPos, state: BlockState): BlockEntity = SvoexGeoBlockEntity(pos, state)

    override fun getRenderShape(state: BlockState): RenderShape = RenderShape.ENTITYBLOCK_ANIMATED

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
        SvoexHorizontalBlockSupport.rotatedShape(northShape, state)

    override fun getCollisionShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape =
        SvoexHorizontalBlockSupport.rotatedShape(northShape, state)

    companion object {
        private val CODEC: MapCodec<SvoexGeoIndexedBlock> = RecordCodecBuilder.mapCodec { instance ->
            instance.group(
                Codec.STRING.fieldOf("indexed_type").forGetter(SvoexGeoIndexedBlock::indexedBlockType),
                propertiesCodec<SvoexGeoIndexedBlock>(),
            ).apply(instance) { id, properties ->
                SvoexGeoIndexedBlock(requireNotNull(SvoexIndexedBlockType.fromId(id)), properties)
            }
        }

        val PROPERTIES: BlockBehaviour.Properties = BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK)
            .strength(3.0f, 9.0f)
            .noOcclusion()
        private val FULL_BLOCK_SHAPE: VoxelShape = Block.box(0.0, 0.0, 0.0, 16.0, 16.0, 16.0)
        private val REVIVE_BEACON_SHAPE: VoxelShape = Block.box(0.0, 0.0, 0.0, 16.0, 17.5, 16.0)
        private val BOUNTY_TERMINAL_SHAPE: VoxelShape = Block.box(0.0, 0.0, 0.0, 16.0, 25.0, 16.0)
    }
}
