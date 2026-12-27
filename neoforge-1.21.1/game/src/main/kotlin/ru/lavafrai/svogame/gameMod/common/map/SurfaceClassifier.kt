package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.FenceBlock
import net.minecraft.world.level.block.LeavesBlock
import net.minecraft.world.level.block.RailBlock
import net.minecraft.world.level.block.RotatedPillarBlock
import net.minecraft.world.level.block.SlabBlock
import net.minecraft.world.level.block.SnowLayerBlock
import net.minecraft.world.level.block.StairBlock
import net.minecraft.world.level.block.state.BlockState

object SurfaceClassifier {
    fun classify(state: BlockState): SurfaceClass = when {
        isWater(state) -> SurfaceClass.WATER
        isRail(state) -> SurfaceClass.RAIL
        isRoad(state) -> SurfaceClass.ROAD
        isVegetation(state) -> SurfaceClass.VEGETATION
        isBuilding(state) -> SurfaceClass.BUILDING
        isGround(state) -> SurfaceClass.GROUND
        else -> SurfaceClass.OTHER
    }

    fun materialScore(state: BlockState): Float = when (classify(state)) {
        SurfaceClass.BUILDING -> 1.0f
        SurfaceClass.ROAD -> 0.75f
        SurfaceClass.RAIL -> 0.65f
        SurfaceClass.OTHER -> if (roofMaterialScore(state) > 0.4f) 0.65f else 0.2f
        else -> 0.0f
    }

    fun roofMaterialScore(state: BlockState): Float {
        val block = state.block
        return when {
            block is StairBlock -> 0.95f
            block is SlabBlock -> 0.85f
            state.`is`(Blocks.BRICKS) || state.`is`(Blocks.BRICK_STAIRS) || state.`is`(Blocks.BRICK_SLAB) -> 0.9f
            state.`is`(Blocks.DARK_OAK_PLANKS) || state.`is`(Blocks.SPRUCE_PLANKS) || state.`is`(Blocks.OAK_PLANKS) -> 0.75f
            state.`is`(Blocks.BLACKSTONE) || state.`is`(Blocks.DEEPSLATE) || state.`is`(Blocks.COBBLED_DEEPSLATE) -> 0.75f
            state.`is`(Blocks.GRAY_CONCRETE) || state.`is`(Blocks.LIGHT_GRAY_CONCRETE) || state.`is`(Blocks.WHITE_CONCRETE) -> 0.7f
            isBuilding(state) -> 0.55f
            else -> 0.0f
        }
    }

    fun rawColor(state: BlockState): Int {
        val block = state.block
        return when {
            state.isAir -> 0xFF101010.toInt()
            isWater(state) -> 0xFF2D5F9A.toInt()
            state.`is`(Blocks.LAVA) -> 0xFFC85C25.toInt()
            state.`is`(Blocks.GRASS_BLOCK) || state.`is`(Blocks.MOSS_BLOCK) -> 0xFF4F8F3A.toInt()
            block is LeavesBlock -> 0xFF356F32.toInt()
            state.`is`(Blocks.SAND) || state.`is`(Blocks.SANDSTONE) || state.`is`(Blocks.RED_SAND) -> 0xFFCAB66B.toInt()
            state.`is`(Blocks.SNOW_BLOCK) || block is SnowLayerBlock || state.`is`(Blocks.ICE) || state.`is`(Blocks.PACKED_ICE) -> 0xFFE6EEF0.toInt()
            state.`is`(Blocks.STONE) || state.`is`(Blocks.COBBLESTONE) -> 0xFF777777.toInt()
            state.`is`(Blocks.DEEPSLATE) || state.`is`(Blocks.COBBLED_DEEPSLATE) || state.`is`(Blocks.BLACKSTONE) -> 0xFF4B4B52.toInt()
            block is RotatedPillarBlock -> 0xFF6D4A2E.toInt()
            isRoad(state) -> 0xFF9C9C94.toInt()
            isRail(state) -> 0xFFB88A3B.toInt()
            isBuilding(state) -> 0xFF858585.toInt()
            isGround(state) -> 0xFF6E5033.toInt()
            else -> 0xFF686868.toInt()
        }
    }

    private fun isWater(state: BlockState): Boolean = state.`is`(Blocks.WATER) || state.`is`(Blocks.ICE) || state.`is`(Blocks.PACKED_ICE) || state.`is`(Blocks.BLUE_ICE)
    private fun isVegetation(state: BlockState): Boolean = state.block is LeavesBlock || state.`is`(Blocks.GRASS_BLOCK) || state.`is`(Blocks.MOSS_BLOCK) || state.`is`(Blocks.VINE) || state.`is`(Blocks.FERN) || state.`is`(Blocks.LARGE_FERN)
    private fun isRail(state: BlockState): Boolean = state.block is RailBlock || state.`is`(Blocks.RAIL) || state.`is`(Blocks.POWERED_RAIL) || state.`is`(Blocks.DETECTOR_RAIL) || state.`is`(Blocks.ACTIVATOR_RAIL)
    private fun isRoad(state: BlockState): Boolean = state.`is`(Blocks.GRAVEL) || state.`is`(Blocks.STONE) || state.`is`(Blocks.COBBLESTONE) || state.`is`(Blocks.SMOOTH_STONE) || state.`is`(Blocks.LIGHT_GRAY_CONCRETE) || state.`is`(Blocks.GRAY_CONCRETE) || state.`is`(Blocks.BLACK_CONCRETE) || state.`is`(Blocks.ANDESITE) || state.`is`(Blocks.POLISHED_ANDESITE)
    private fun isBuilding(state: BlockState): Boolean {
        val block = state.block
        return block is StairBlock || block is SlabBlock || block is FenceBlock ||
            state.`is`(Blocks.BRICKS) || state.`is`(Blocks.BRICK_STAIRS) || state.`is`(Blocks.BRICK_SLAB) ||
            state.`is`(Blocks.OAK_PLANKS) || state.`is`(Blocks.SPRUCE_PLANKS) || state.`is`(Blocks.BIRCH_PLANKS) || state.`is`(Blocks.JUNGLE_PLANKS) || state.`is`(Blocks.ACACIA_PLANKS) || state.`is`(Blocks.DARK_OAK_PLANKS) ||
            state.`is`(Blocks.WHITE_CONCRETE) || state.`is`(Blocks.LIGHT_GRAY_CONCRETE) || state.`is`(Blocks.GRAY_CONCRETE) || state.`is`(Blocks.BLACK_CONCRETE) ||
            state.`is`(Blocks.IRON_BLOCK) || state.`is`(Blocks.SMOOTH_STONE) || state.`is`(Blocks.STONE_BRICKS) || state.`is`(Blocks.GLASS)
    }
    private fun isGround(state: BlockState): Boolean = state.`is`(Blocks.DIRT) || state.`is`(Blocks.COARSE_DIRT) || state.`is`(Blocks.ROOTED_DIRT) || state.`is`(Blocks.PODZOL) || state.`is`(Blocks.MUD) || state.`is`(Blocks.SAND) || state.`is`(Blocks.RED_SAND)
}
