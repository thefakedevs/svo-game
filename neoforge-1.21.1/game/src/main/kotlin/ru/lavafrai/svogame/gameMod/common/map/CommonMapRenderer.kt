package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.core.BlockPos
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.TicketType
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.SnowLayerBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.material.MapColor
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap
import java.util.concurrent.CompletableFuture
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

object CommonMapRenderer {
    private const val SCAN_BUDGET_NS = 4_000_000L
    private const val MAX_PENDING = 16
    private const val TIMEOUT_TICKS = 20 * 180
    private val ticket = TicketType.create<Long>("svocraft_map", Comparator.naturalOrder(), TIMEOUT_TICKS + 100)
    private var active: Job? = null

    /** All world access, progress notifications and future completion happen on the server thread. */
    fun render(
        level: ServerLevel,
        bounds: EventMapBounds,
        mode: MapRenderMode = MapRenderMode.TACTICAL,
        progress: (String) -> Unit,
    ): CompletableFuture<CommonMapMetadata> {
        val result = CompletableFuture<CommonMapMetadata>()
        try {
            check(level.server.isSameThread) { "Start the map render on the server thread" }
            check(active == null) { "A map render is already running" }
            require(bounds.valid()) { "Invalid map bounds or image dimensions" }
            val columns = ((bounds.maxX - 1) shr 4) - (bounds.minX shr 4) + 1
            val rows = ((bounds.maxZ - 1) shr 4) - (bounds.minZ shr 4) + 1
            require(columns.toLong() * rows <= 257L * 257) { "Map area exceeds the limit of 66049 chunks" }
            progress("Rendering ${mode.commandName} ${bounds.imageWidth}×${bounds.imageHeight}, X [${bounds.minX}, ${bounds.maxX}), Z [${bounds.minZ}, ${bounds.maxZ})")
            active = Job(level, bounds, mode, progress, result)
        } catch (e: Exception) {
            result.completeExceptionally(e)
        }
        return result
    }

    fun tick(server: MinecraftServer) {
        val job = active ?: return
        if (job.level.server !== server) return
        if (job.result.isCancelled) return cancel(server)
        try {
            val metadata = job.step() ?: return
            active = null
            CommonMapServerState.invalidate(server)
            job.result.complete(metadata)
        } catch (e: Exception) {
            active = null
            job.cleanup()
            job.result.completeExceptionally(e.cause ?: e)
        }
    }

    fun cancel(server: MinecraftServer) {
        val job = active ?: return
        if (job.level.server !== server) return
        active = null
        job.cleanup()
        job.result.cancel(false)
    }

    fun defaultRenderBounds(): EventMapBounds = EventMapBounds.fallback()

    fun boundsFor(minX: Int, minZ: Int, maxX: Int, maxZ: Int, scaleFactor: Int): EventMapBounds {
        val width = abs(maxX.toLong() - minX)
        val height = abs(maxZ.toLong() - minZ)
        val scale = minOf(scaleFactor.coerceIn(1, 8).toDouble(), EventMapBounds.MAX_SIZE.toDouble() / maxOf(width, height, 1))
        return EventMapBounds(
            minOf(minX, maxX), minOf(minZ, maxZ), maxOf(minX, maxX), maxOf(minZ, maxZ),
            (width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1),
        )
    }

    private data class Strip(val chunk: Int, val indices: IntRange)

    // Sample the centre of each cell, at most once per block. Integer coordinates
    // avoid floating-point seams at negative chunk boundaries and nonintegral scales.
    private class Axis(min: Int, max: Int, size: Int) {
        val blocks = IntArray(minOf(max - min, size)) { i ->
            min + ((2L * i + 1) * (max - min) / (2L * minOf(max - min, size))).toInt()
        }
        val strips = buildList {
            var first = 0
            while (first < blocks.size) {
                val chunk = blocks[first] shr 4
                var end = first + 1
                while (end < blocks.size && (blocks[end] shr 4) == chunk) end++
                add(Strip(chunk, first until end))
                first = end
            }
        }
    }

    private class Tile(val x: Strip, val z: Strip, val started: Int) {
        val pos = ChunkPos(x.chunk, z.chunk)
    }

    private class Job(
        val level: ServerLevel,
        private val bounds: EventMapBounds,
        private val mode: MapRenderMode,
        private val progress: (String) -> Unit,
        val result: CompletableFuture<CommonMapMetadata>,
    ) {
        private val x = Axis(bounds.minX, bounds.maxX, bounds.imageWidth)
        private val z = Axis(bounds.minZ, bounds.maxZ, bounds.imageHeight)
        private val count = x.strips.size * z.strips.size
        private val cache = IdentityHashMap<BlockState, MapMaterial>()
        private val pending = ArrayList<Tile>(MAX_PENDING)
        private val pos = BlockPos.MutableBlockPos()
        private val data = MapRenderData(
            x.blocks.size, z.blocks.size,
            vanillaColors = if (mode == MapRenderMode.RKKA || mode == MapRenderMode.VANILLA)
                ByteArray(x.blocks.size * z.blocks.size) else null,
        )
        private var encoder: CompletableFuture<CommonMapStorage.Staged>? = null
        private var next = 0
        private var ticks = 0
        private var lastProgress = -1

        fun step(): CommonMapMetadata? {
            encoder?.let { future ->
                val staged = future.getNow(null) ?: return null
                return CommonMapStorage.publish(level.server, staged)
            }
            ticks++
            val deadline = System.nanoTime() + SCAN_BUDGET_NS
            val iterator = pending.iterator()
            while (iterator.hasNext() && System.nanoTime() < deadline) {
                val tile = iterator.next()
                check(ticks - tile.started < TIMEOUT_TICKS) { "Timed out loading chunk ${tile.pos}" }
                if (scanIfReady(tile)) {
                    release(tile)
                    iterator.remove()
                }
            }
            while (next < count && pending.size < MAX_PENDING && System.nanoTime() < deadline) {
                val tile = Tile(x.strips[next % x.strips.size], z.strips[next / x.strips.size], ticks)
                next++
                if (!scanIfReady(tile)) {
                    // getChunkFuture blocks when called from the server thread. Use a
                    // bounded window of FULL tickets and poll them during later ticks.
                    level.chunkSource.addRegionTicket(ticket, tile.pos, 0, tile.pos.toLong())
                    pending.add(tile)
                }
            }
            val done = next - pending.size
            val percent = done * 100 / count
            if (percent / 5 != lastProgress || ticks % 200 == 0) {
                lastProgress = percent / 5
                progress("Map scan $percent% ($done/$count chunks)")
            }
            if (done == count) {
                val directory = CommonMapStorage.directory(level.server)
                val dimension = level.dimension().location().toString()
                val context = MapRenderContext(mode, bounds)
                val snapshot = data
                cache.clear()
                progress("Encoding PNG…")
                encoder = CompletableFuture.supplyAsync {
                    CommonMapStorage.stage(directory, dimension, context, encode(snapshot, context))
                }
            }
            return null
        }

        private fun scanIfReady(tile: Tile): Boolean {
            val chunk = level.chunkSource.getChunkNow(tile.x.chunk, tile.z.chunk) ?: return false
            for (row in tile.z.indices) for (column in tile.x.indices) {
                sample(chunk, x.blocks[column], z.blocks[row], data.index(column, row))
            }
            return true
        }

        private fun sample(chunk: LevelChunk, blockX: Int, blockZ: Int, index: Int) {
            // ChunkAccess.getHeight returns the top block, unlike Level.getHeight (+1).
            var top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, blockX and 15, blockZ and 15)
                .coerceAtLeast(level.minBuildHeight)
            pos.set(blockX, top, blockZ)
            var state = chunk.getBlockState(pos)
            // Only the two topographic styles see through a snow layer. Keep full snow blocks,
            // powdered snow and ice as surface features. This uses the already loaded chunk.
            if (mode.isTopographic && state.block is SnowLayerBlock) {
                while (top > level.minBuildHeight && (state.isAir || state.block is SnowLayerBlock)) {
                    top--
                    pos.setY(top)
                    state = chunk.getBlockState(pos)
                }
            }
            data.heights[index] = top + 1
            val colors = data.vanillaColors
            if (colors != null) {
                colors[index] = state.getMapColor(level, pos).id.toByte()
            } else {
                data.materials[index] = cache.getOrPut(state) {
                    MapMaterial(
                        SurfaceClassifier.classify(state), SurfaceClassifier.materialScore(state),
                        SurfaceClassifier.roofMaterialScore(state), SurfaceClassifier.rawColor(state),
                        if (mode.isTopographic) MapCover.classify(state) else MapCover.OTHER,
                    )
                }
            }
        }

        private fun release(tile: Tile) {
            level.chunkSource.removeRegionTicket(ticket, tile.pos, 0, tile.pos.toLong())
        }

        fun cleanup() {
            pending.forEach(::release)
            pending.clear()
            encoder?.thenAccept { it.close() }
        }
    }

    private fun encode(data: MapRenderData, context: MapRenderContext): ByteArray {
        when (context.mode) {
            MapRenderMode.TACTICAL, MapRenderMode.URBAN, MapRenderMode.DEBUG_ROOFS -> RoofDetector.apply(data)
            else -> Unit
        }
        val style = MapRenderStyles.get(context.mode)
        val image = BufferedImage(data.width, data.height, BufferedImage.TYPE_INT_ARGB)
        val pixels = (image.raster.dataBuffer as DataBufferInt).data
        for (i in pixels.indices) {
            val color = data.vanillaColors?.let {
                val north = data.heights[(i - data.width).coerceAtLeast(0)]
                val brightness = when {
                    i < data.width -> MapColor.Brightness.NORMAL
                    data.heights[i] > north -> MapColor.Brightness.HIGH
                    data.heights[i] < north -> MapColor.Brightness.LOW
                    else -> MapColor.Brightness.NORMAL
                }
                val abgr = MapColor.byId(it[i].toInt()).calculateRGBColor(brightness)
                (abgr and 0xFF00FF00.toInt()) or ((abgr and 255) shl 16) or ((abgr shr 16) and 255)
            } ?: 0
            pixels[i] = style.resolvePixel(MapSurfaceSample(data.materials[i], data.heights[i], color), context)
        }
        style.postProcess(image, data, context)

        val bounds = context.bounds
        val output = if (image.width == bounds.imageWidth && image.height == bounds.imageHeight) image else {
            // Nearest neighbour keeps thin roads and roof outlines crisp, even at 8x.
            BufferedImage(bounds.imageWidth, bounds.imageHeight, BufferedImage.TYPE_INT_ARGB).also { target ->
                val graphics = target.createGraphics()
                try {
                    graphics.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                        java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR)
                    graphics.drawImage(image, 0, 0, target.width, target.height, null)
                } finally {
                    graphics.dispose()
                }
            }
        }
        val bytes = ByteArrayOutputStream()
        MemoryCacheImageOutputStream(bytes).use { check(ImageIO.write(output, "png", it)) }
        return bytes.toByteArray()
    }
}
