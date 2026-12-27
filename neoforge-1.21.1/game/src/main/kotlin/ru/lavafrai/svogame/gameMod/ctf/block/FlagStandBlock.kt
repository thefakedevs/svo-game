package ru.lavafrai.svogame.gameMod.ctf.block

import net.minecraft.core.BlockPos
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.VoxelShape

class FlagStandBlock: Block(
    PROPERTIES
) {
    companion object {
        // Копируем свойства из дубовых досок, но отключаем окклюзию (блок не будет считаться полноразмерным по освещению/затенению)
        val PROPERTIES = BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_PLANKS).noOcclusion()
        // Форма полублока: 0..16 по X/Z и 0..8 по Y (половина высоты блока)
        private val SHAPE: VoxelShape = Block.box(0.0, 0.0, 0.0, 16.0, 8.0, 16.0)
    }

    override fun getShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape {
        return SHAPE
    }

    override fun getCollisionShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape {
        return SHAPE
    }
}
