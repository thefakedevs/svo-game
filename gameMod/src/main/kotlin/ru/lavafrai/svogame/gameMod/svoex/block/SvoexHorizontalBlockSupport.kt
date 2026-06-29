package ru.lavafrai.svogame.gameMod.svoex.block

import net.minecraft.core.Direction
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.DirectionProperty
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape

object SvoexHorizontalBlockSupport {
    val FACING: DirectionProperty = BlockStateProperties.HORIZONTAL_FACING

    fun placementState(defaultState: BlockState, context: BlockPlaceContext): BlockState =
        defaultState.setValue(FACING, context.horizontalDirection.opposite)

    fun rotatedShape(northShape: VoxelShape, state: BlockState): VoxelShape =
        rotateHorizontal(northShape, state.getValue(FACING))

    private fun rotateHorizontal(shape: VoxelShape, facing: Direction): VoxelShape {
        if (facing == Direction.NORTH) return shape
        var result = Shapes.empty()
        shape.toAabbs().forEach { box ->
            val rotated = when (facing) {
                Direction.SOUTH -> Shapes.create(
                    1.0 - box.maxX,
                    box.minY,
                    1.0 - box.maxZ,
                    1.0 - box.minX,
                    box.maxY,
                    1.0 - box.minZ,
                )
                Direction.EAST -> Shapes.create(
                    1.0 - box.maxZ,
                    box.minY,
                    box.minX,
                    1.0 - box.minZ,
                    box.maxY,
                    box.maxX,
                )
                Direction.WEST -> Shapes.create(
                    box.minZ,
                    box.minY,
                    1.0 - box.maxX,
                    box.maxZ,
                    box.maxY,
                    1.0 - box.minX,
                )
                else -> Shapes.create(box)
            }
            result = Shapes.or(result, rotated)
        }
        return result.optimize()
    }
}
