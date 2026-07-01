package ru.lavafrai.svogame.gameMod.svoex.map

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.material.MapColor
import net.minecraft.world.level.levelgen.Heightmap
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.security.MessageDigest
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

object ExtractionMapRenderer {
    fun render(
        level: ServerLevel,
        bounds: EventMapBounds,
        mode: MapRenderMode = MapRenderMode.TACTICAL,
        progress: (String) -> Unit,
    ): ExtractionMapMetadata {
        require(bounds.maxX > bounds.minX) { "maxX must be greater than minX" }
        require(bounds.maxZ > bounds.minZ) { "maxZ must be greater than minZ" }
        require(bounds.imageWidth in 1..4096) { "imageWidth must be 1..4096" }
        require(bounds.imageHeight in 1..4096) { "imageHeight must be 1..4096" }

        val server = level.server
        val context = MapRenderContext(mode, bounds)
        progress("Rendering ${mode.commandName} extraction map ${bounds.imageWidth}x${bounds.imageHeight} for X ${bounds.minX}..${bounds.maxX}, Z ${bounds.minZ}..${bounds.maxZ}")
        val data = scan(level, bounds, progress)
        RoofDetector.apply(data)

        val style = MapRenderStyles.get(mode)
        val image = BufferedImage(bounds.imageWidth, bounds.imageHeight, BufferedImage.TYPE_INT_ARGB)
        for (py in 0 until bounds.imageHeight) {
            for (px in 0 until bounds.imageWidth) {
                val sample = data.sample(px, py)
                image.setRGB(px, py, style.resolvePixel(sample, context))
            }
        }
        style.postProcess(image, data, context)

        Files.createDirectories(ExtractionMapStorage.directory(server))
        val png = ExtractionMapStorage.pngPath(server)
        ImageIO.write(image, "png", png.toFile())
        val bytes = Files.readAllBytes(png)
        val hash = sha256(bytes)
        val metadata = ExtractionMapMetadata(
            mapId = ru.lavafrai.svogame.gameMod.svoex.network.EXTRACTION_MAP_ID,
            mode = mode,
            bounds = bounds,
            imageHash = hash,
            imagePath = png.fileName.toString(),
        )
        ExtractionMapStorage.save(server, metadata)
        progress("Map render saved: $png (${bytes.size} bytes, sha256=$hash, mode=${mode.commandName})")
        return metadata
    }

    fun defaultRenderBounds(): EventMapBounds = EventMapBounds.fallback()

    fun boundsFor(minX: Int, minZ: Int, maxX: Int, maxZ: Int, scaleFactor: Int): EventMapBounds {
        val scale = scaleFactor.coerceIn(1, 8)
        val width = (abs(maxX - minX) * scale).coerceIn(1, 4096)
        val height = (abs(maxZ - minZ) * scale).coerceIn(1, 4096)
        return EventMapBounds(
            minX = min(minX, maxX),
            minZ = min(minZ, maxZ),
            maxX = max(minX, maxX),
            maxZ = max(minZ, maxZ),
            imageWidth = width,
            imageHeight = height,
        )
    }

    private fun scan(level: ServerLevel, bounds: EventMapBounds, progress: (String) -> Unit): MapRenderData {
        val size = bounds.imageWidth * bounds.imageHeight
        val samples = arrayOfNulls<MapSurfaceSample>(size)
        val heights = IntArray(size)
        val classes = Array(size) { SurfaceClass.OTHER }
        val rowsPerNotice = max(1, bounds.imageHeight / 20)
        var lastChunk: ChunkPos? = null
        val previousColumnHeights = IntArray(bounds.imageWidth) { level.minBuildHeight }

        for (py in 0 until bounds.imageHeight) {
            val z = bounds.minZ + (py.toDouble() / bounds.imageHeight.toDouble()) * (bounds.maxZ - bounds.minZ).toDouble()
            val blockZ = floor(z).toInt()
            for (px in 0 until bounds.imageWidth) {
                val x = bounds.minX + (px.toDouble() / bounds.imageWidth.toDouble()) * (bounds.maxX - bounds.minX).toDouble()
                val blockX = floor(x).toInt()
                val chunk = ChunkPos(blockX shr 4, blockZ shr 4)
                if (chunk != lastChunk) {
                    level.getChunk(chunk.x, chunk.z)
                    lastChunk = chunk
                }
                val y = level.getHeight(Heightmap.Types.WORLD_SURFACE, blockX, blockZ).coerceAtLeast(level.minBuildHeight + 1)
                val pos = BlockPos(blockX, y - 1, blockZ)
                val state = level.getBlockState(pos)
                val surfaceClass = SurfaceClassifier.classify(state)
                val index = py * bounds.imageWidth + px
                heights[index] = y
                classes[index] = surfaceClass
                samples[index] = MapSurfaceSample(
                    pixelX = px,
                    pixelY = py,
                    blockX = blockX,
                    blockZ = blockZ,
                    topY = y,
                    state = state,
                    biome = level.getBiome(pos),
                    surfaceClass = surfaceClass,
                    materialScore = SurfaceClassifier.materialScore(state),
                    roofMaterialScore = SurfaceClassifier.roofMaterialScore(state),
                    vanillaMapColor = vanillaMapColor(level, pos, state, y, previousColumnHeights[px]),
                )
                previousColumnHeights[px] = y
            }
            if (py == 0 || py == bounds.imageHeight - 1 || py % rowsPerNotice == 0) {
                progress("Map scan progress: ${(py + 1) * 100 / bounds.imageHeight}%")
            }
        }

        @Suppress("UNCHECKED_CAST")
        return MapRenderData(
            width = bounds.imageWidth,
            height = bounds.imageHeight,
            samples = samples as Array<MapSurfaceSample>,
            heights = heights,
            surfaceClasses = classes,
            roofMask = BooleanArray(size),
            flatRoofMask = BooleanArray(size),
            pitchedRoofMask = BooleanArray(size),
        )
    }

    private fun vanillaMapColor(level: ServerLevel, pos: BlockPos, state: net.minecraft.world.level.block.state.BlockState, height: Int, previousHeight: Int): Int {
        val brightness = when {
            height > previousHeight -> MapColor.Brightness.HIGH
            height < previousHeight -> MapColor.Brightness.LOW
            else -> MapColor.Brightness.NORMAL
        }
        return swapRedBlue(state.getMapColor(level, pos).calculateRGBColor(brightness))
    }

    private fun swapRedBlue(argb: Int): Int {
        val alpha = argb and -0x1000000
        val red = (argb shr 16) and 0xFF
        val green = argb and 0x0000FF00
        val blue = argb and 0xFF
        return alpha or (blue shl 16) or green or red
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
