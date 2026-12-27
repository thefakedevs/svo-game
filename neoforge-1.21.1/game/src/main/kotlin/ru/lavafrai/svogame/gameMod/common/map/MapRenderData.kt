package ru.lavafrai.svogame.gameMod.common.map

// Shared per block state. No world, biome or mutable chunk data crosses into the encoder.
data class MapMaterial @JvmOverloads constructor(
    val surfaceClass: SurfaceClass,
    val materialScore: Float,
    val roofMaterialScore: Float,
    val rawColor: Int,
    val cover: MapCover = MapCover.OTHER,
) {
    companion object {
        val EMPTY = MapMaterial(SurfaceClass.OTHER, 0f, 0f, 0)
    }
}

data class MapSurfaceSample(
    val material: MapMaterial,
    val topY: Int,
    val vanillaMapColor: Int,
) {
    val surfaceClass get() = material.surfaceClass
}

data class MapRenderData(
    val width: Int,
    val height: Int,
    val materials: Array<MapMaterial> = Array(width * height) { MapMaterial.EMPTY },
    val heights: IntArray = IntArray(width * height),
    val vanillaColors: ByteArray? = null,
) {
    val roofMask by lazy { BooleanArray(width * height) }
    val flatRoofMask by lazy { BooleanArray(width * height) }
    val pitchedRoofMask by lazy { BooleanArray(width * height) }

    fun index(x: Int, y: Int): Int = y * width + x
    fun heightAt(x: Int, y: Int): Int = heights[index(x, y)]
}

data class MapRenderContext(
    val mode: MapRenderMode,
    val bounds: EventMapBounds,
)
