package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.core.Holder
import net.minecraft.world.level.biome.Biome
import net.minecraft.world.level.block.state.BlockState

data class MapSurfaceSample(
    val pixelX: Int,
    val pixelY: Int,
    val blockX: Int,
    val blockZ: Int,
    val topY: Int,
    val state: BlockState,
    val biome: Holder<Biome>,
    val surfaceClass: SurfaceClass,
    val materialScore: Float,
    val roofMaterialScore: Float,
    val vanillaMapColor: Int,
)

data class MapRenderData(
    val width: Int,
    val height: Int,
    val samples: Array<MapSurfaceSample>,
    val heights: IntArray,
    val surfaceClasses: Array<SurfaceClass>,
    val roofMask: BooleanArray,
    val flatRoofMask: BooleanArray,
    val pitchedRoofMask: BooleanArray,
) {
    fun index(x: Int, y: Int): Int = y * width + x
    fun sample(x: Int, y: Int): MapSurfaceSample = samples[index(x, y)]
    fun heightAt(x: Int, y: Int): Int = heights[index(x, y)]
    fun roofKindAt(index: Int): RoofKind = when {
        flatRoofMask[index] -> RoofKind.FLAT
        pitchedRoofMask[index] -> RoofKind.PITCHED
        roofMask[index] -> RoofKind.FLAT
        else -> RoofKind.NONE
    }
}

data class MapRenderContext(
    val mode: MapRenderMode,
    val bounds: EventMapBounds,
)
