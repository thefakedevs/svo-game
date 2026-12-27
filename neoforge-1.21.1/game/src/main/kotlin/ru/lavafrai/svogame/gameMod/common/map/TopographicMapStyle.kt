package ru.lavafrai.svogame.gameMod.common.map

import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import kotlin.math.roundToInt

/** Render from the immutable snapshot on the encoder thread. No level or registry lookups here. */
internal class TopographicMapStyle(override val mode: MapRenderMode) : MapRenderStyle {
    private val winter = mode == MapRenderMode.WINTER
    private val forest = if (winter) 0x52776e else 0x385d49
    private val underbrush = if (winter) 0x859e91 else 0x66805c
    private val open = if (winter) 0xe3e9e9 else 0xb8bc98
    private val water = if (winter) 0x7ab5cf else 0x588cab
    private val bank = if (winter) 0xd4c093 else 0xd9bf82
    private val roof = if (winter) 0xa18a81 else 0xb88968
    private val outline = if (winter) 0x473d3a else 0x48362c
    private val road = if (winter) 0x424e5b else 0xfff0cc
    private val shoulder = if (winter) 0x79878e else 0x938469
    private val path = if (winter) 0xb0a38b else 0xdebf83
    private val obstacle = if (winter) 0x626664 else 0x61594c
    private val shore = mix(water, 0x184667, 42)
    private val roadEdge = mix(road, shoulder, 45)
    private val pathEdge = mix(path, obstacle, 23)

    override fun resolvePixel(sample: MapSurfaceSample, context: MapRenderContext) = when (sample.material.cover) {
        MapCover.OPEN, MapCover.POWDER -> open
        MapCover.FOREST -> forest
        MapCover.WATER -> water
        MapCover.BANK -> bank
        MapCover.ROAD -> road
        MapCover.PATH -> path
        MapCover.SHOULDER -> shoulder
        MapCover.RAIL -> 0x423e31
        MapCover.OBSTACLE, MapCover.OTHER -> obstacle
        MapCover.ROOF -> roof
    } or 0xff000000.toInt()

    override fun postProcess(image: BufferedImage, data: MapRenderData, context: MapRenderContext) {
        val pixels = (image.raster.dataBuffer as DataBufferInt).data
        val terrain = Terrain(data)
        for (i in pixels.indices) {
            val x = i % data.width
            val z = i / data.width
            val h = terrain.relief[i].toInt()
            val type = terrain.coverAt(i)
            val base = pixels[i]
            val color = when (type) {
                MapCover.WATER -> if (terrain.edge(x, z, type)) shore else base
                MapCover.FOREST -> {
                    val needles = mix(base, underbrush, (38 - 2 * h).coerceIn(0, 37))
                    shade(needles, terrain.slope(x, z) * 2 + (h - 8).coerceIn(-4, 4))
                }
                MapCover.OPEN, MapCover.POWDER -> {
                    val ground = mix(base, underbrush, terrain.density[i].toInt())
                    val snow = if (type == MapCover.POWDER) 7 else 0
                    shade(ground, (h * 2).coerceIn(-4, 5) - snow)
                }
                MapCover.ROAD -> if (terrain.edge(x, z, type)) roadEdge else base
                MapCover.PATH -> if (terrain.edge(x, z, type)) pathEdge else base
                MapCover.BANK, MapCover.SHOULDER, MapCover.RAIL, MapCover.OTHER -> base
                MapCover.OBSTACLE -> obstacle
                MapCover.ROOF -> if (terrain.edge(x, z, type)) outline else {
                    shade(roof, (h / 2).coerceIn(0, 24) + terrain.slope(x, z) * 2)
                }
            }
            val shadow = if (type == MapCover.FOREST || type == MapCover.ROOF) 0 else terrain.shadow(x, z, i)
            pixels[i] = shade(color, -shadow)
        }
    }

    private fun shade(rgb: Int, delta: Int): Int {
        fun channel(shift: Int) = (((rgb ushr shift) and 255) + delta).coerceIn(0, 255)
        return 0xff000000.toInt() or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun mix(a: Int, b: Int, percent: Int): Int {
        val p = percent.coerceIn(0, 100)
        fun channel(shift: Int) = (((a ushr shift) and 255) * (100 - p) + ((b ushr shift) and 255) * p) / 100
        return (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /** Five bytes per sample and a scanline. A fresh instance is confined to each render job. */
    private class Terrain(data: MapRenderData) {
        private val width = data.width
        private val height = data.height
        private val heights = data.heights
        private val cover = ByteArray(heights.size) { data.materials[it].cover.ordinal.toByte() }
        val relief = ShortArray(heights.size) { Short.MIN_VALUE }
        val density = ShortArray(heights.size)

        init {
            estimateGround()
            identifyRoofs()
            // Blend the forest floor with nearby crowns. A single tree stays individually visible.
            area(7, { if (coverAt(it) == MapCover.FOREST) 1 else 0 }) { i, n ->
                density[i] = (n * 55 / 100).toShort()
            }
            area(3, { if (coverAt(it) == MapCover.FOREST) 1 else 0 }) { i, n ->
                density[i] = (density[i] + n * 3 / 2).coerceAtMost(100).toShort()
            }
        }

        fun coverAt(i: Int) = MapCover.entries[cover[i].toInt()]

        private fun estimateGround() {
            var count = 0
            var total = 0L
            for (i in cover.indices) if (coverAt(i).groundReference) {
                total += heights[i] - 1
                count++
            }
            val fallback = if (count > 0) (total / count).toInt() else (heights.minOrNull() ?: 1) - 1
            // Streets usually have open ground nearby. Wide buildings need a second, wider pass.
            for (radius in intArrayOf(12, 32)) {
                area(radius, { if (coverAt(it).groundReference) 1 else 0 }) { i, n ->
                    density[i] = n.toShort()
                }
                area(radius, { if (coverAt(it).groundReference) heights[it] - 1 else 0 }) { i, sum ->
                    val samples = density[i].toInt()
                    if (relief[i] == Short.MIN_VALUE && (radius == 32 || samples >= 10)) {
                        val ground = if (samples > 0) (sum.toFloat() / samples).roundToInt() else fallback
                        relief[i] = (heights[i] - 1 - ground).toShort()
                    }
                }
            }
        }

        private fun identifyRoofs() {
            for (i in cover.indices) {
                val type = coverAt(i)
                if (type == MapCover.ROAD || type == MapCover.SHOULDER || type == MapCover.OTHER) {
                    if (relief[i] > 2) cover[i] = MapCover.ROOF.ordinal.toByte()
                }
            }
            // Thin raised details such as lamps or isolated posts are not buildings.
            area(2, { if (coverAt(it) == MapCover.ROOF) 1 else 0 }) { i, n ->
                density[i] = n.toShort()
            }
            for (i in cover.indices) {
                if (coverAt(i) == MapCover.ROOF && density[i] < 8) cover[i] = MapCover.OBSTACLE.ordinal.toByte()
            }
        }

        /** Sliding sums over a clipped square, linear in the number of cells regardless of radius. */
        private inline fun area(radius: Int, value: (Int) -> Int, write: (Int, Int) -> Unit) {
            val columns = IntArray(width)
            for (z in 0 until minOf(radius, height)) {
                for (x in columns.indices) columns[x] += value(z * width + x)
            }
            for (z in 0 until height) {
                val add = (z + radius) * width
                val remove = (z - radius - 1) * width
                if (z + radius < height) for (x in columns.indices) columns[x] += value(add + x)
                if (remove >= 0) for (x in columns.indices) columns[x] -= value(remove + x)
                var sum = 0
                for (x in 0 until minOf(radius, width)) sum += columns[x]
                for (x in columns.indices) {
                    if (x + radius < width) sum += columns[x + radius]
                    if (x > radius) sum -= columns[x - radius - 1]
                    write(z * width + x, sum)
                }
            }
        }

        private fun index(x: Int, z: Int) = z.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)

        fun edge(x: Int, z: Int, type: MapCover) =
            coverAt(index(x - 1, z)) != type || coverAt(index(x + 1, z)) != type ||
                coverAt(index(x, z - 1)) != type || coverAt(index(x, z + 1)) != type

        fun slope(x: Int, z: Int) = (heights[index(x + 1, z + 1)] - heights[index(x - 1, z - 1)]).coerceIn(-5, 5)

        fun shadow(x: Int, z: Int, i: Int): Int {
            var strength = 0
            for (d in 1..6) {
                val other = index(x - d, z - d)
                val rise = heights[other] - heights[i]
                when (coverAt(other)) {
                    MapCover.FOREST -> if (rise > d * 4) strength = maxOf(strength, 22 - 3 * d)
                    MapCover.ROOF -> if (rise > d * 5) strength = maxOf(strength, 45 - 4 * d)
                    MapCover.OBSTACLE, MapCover.OTHER -> if (d == 1 && rise > 1) strength = maxOf(strength, 15)
                    else -> Unit
                }
            }
            return strength
        }
    }
}
