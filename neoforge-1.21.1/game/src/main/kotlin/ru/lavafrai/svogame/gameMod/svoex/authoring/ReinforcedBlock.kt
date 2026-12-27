package ru.lavafrai.svogame.gameMod.svoex.authoring

import net.minecraft.core.Direction
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import ru.lavafrai.svogame.gameMod.svoex.block.SvoexHorizontalBlockSupport

class ReinforcedBlock(base: Block) : Block(
    BlockBehaviour.Properties.ofFullCopy(base)
        .strength(30.0f, 1200.0f)
        .sound(SoundType.NETHERITE_BLOCK)
        .requiresCorrectToolForDrops()
) {
    init {
        registerDefaultState(stateDefinition.any().setValue(SvoexHorizontalBlockSupport.FACING, Direction.NORTH))
    }

    override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
        builder.add(SvoexHorizontalBlockSupport.FACING)
    }

    override fun getStateForPlacement(context: BlockPlaceContext): BlockState =
        SvoexHorizontalBlockSupport.placementState(defaultBlockState(), context)
}
