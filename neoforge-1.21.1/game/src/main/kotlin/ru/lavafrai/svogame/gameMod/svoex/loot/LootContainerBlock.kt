package ru.lavafrai.svogame.gameMod.svoex.loot

import com.mojang.serialization.MapCodec
import net.minecraft.core.component.DataComponents
import com.mojang.logging.LogUtils
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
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

class LootContainerBlock(properties: BlockBehaviour.Properties = PROPERTIES) : BaseEntityBlock(properties), IndexedBlockProvider {
    override fun codec(): MapCodec<LootContainerBlock> = CODEC

    override val indexedBlockType: String = SvoexIndexedBlockType.LOOT_CONTAINER.id
    private val logger = LogUtils.getLogger()

    init {
        registerDefaultState(stateDefinition.any().setValue(SvoexHorizontalBlockSupport.FACING, Direction.NORTH))
    }

    override fun newBlockEntity(pos: BlockPos, state: BlockState): BlockEntity = LootContainerBlockEntity(pos, state)

    override fun getRenderShape(state: BlockState): RenderShape = RenderShape.MODEL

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

    override fun setPlacedBy(level: Level, pos: BlockPos, state: BlockState, placer: LivingEntity?, stack: ItemStack) {
        super.setPlacedBy(level, pos, state, placer, stack)
        val blockEntity = level.getBlockEntity(pos) as? LootContainerBlockEntity ?: return
        val tag = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()
        val lootTableId = tag?.getString("svoexLootTableId")?.ifBlank { null }
            ?: LootContainerBlockEntity.DEFAULT_LOOT_TABLE_ID
        blockEntity.configureLootTable(lootTableId)
        IndexedBlocks.recordPresent(level, pos, state.block)
        logger.info("[SVOEX] Loot container placed lootTableId=" + blockEntity.lootTableId + " pos=" + pos.x + "," + pos.y + "," + pos.z)
    }

    override fun getShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape =
        SvoexHorizontalBlockSupport.rotatedShape(SHAPE, state)

    override fun getCollisionShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape =
        SvoexHorizontalBlockSupport.rotatedShape(SHAPE, state)

    companion object {
        private val CODEC: MapCodec<LootContainerBlock> = simpleCodec(::LootContainerBlock)
        val PROPERTIES: BlockBehaviour.Properties = BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK)
            .strength(3.0f, 9.0f)
            .noOcclusion()
        private val SHAPE: VoxelShape = Block.box(0.0, 0.0, 0.0, 16.0, 16.0, 16.0)
    }
}
