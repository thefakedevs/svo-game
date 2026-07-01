package ru.lavafrai.svogame.gameMod.svoex.map

import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LeavesBlock
import net.minecraft.world.level.block.Rotation
import net.minecraft.world.level.block.SnowLayerBlock
import net.minecraft.world.level.block.state.BlockState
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
    fun render(level: ServerLevel, bounds: EventMapBounds, progress: (String) -> Unit): ExtractionMapMetadata {
        require(bounds.maxX > bounds.minX) { "maxX must be greater than minX" }
        require(bounds.maxZ > bounds.minZ) { "maxZ must be greater than minZ" }
        require(bounds.imageWidth in 1..4096) { "imageWidth must be 1..4096" }
        require(bounds.imageHeight in 1..4096) { "imageHeight must be 1..4096" }

        val server = level.server
        val image = BufferedImage(bounds.imageWidth, bounds.imageHeight, BufferedImage.TYPE_INT_ARGB)
        val previousHeights = IntArray(bounds.imageWidth) { level.minBuildHeight }
        val rowsPerNotice = max(1, bounds.imageHeight / 20)
        var lastChunk: ChunkPos? = null

        progress("Rendering extraction map ${bounds.imageWidth}x${bounds.imageHeight} for X ${bounds.minX}..${bounds.maxX}, Z ${bounds.minZ}..${bounds.maxZ}")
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
                val color = shade(resolveColor(state), y - previousHeights[px])
                previousHeights[px] = y
                image.setRGB(px, py, color)
            }
            if (py == 0 || py == bounds.imageHeight - 1 || py % rowsPerNotice == 0) {
                progress("Map render progress: ${(py + 1) * 100 / bounds.imageHeight}%")
            }
        }

        Files.createDirectories(ExtractionMapStorage.directory(server))
        val png = ExtractionMapStorage.pngPath(server)
        ImageIO.write(image, "png", png.toFile())
        val bytes = Files.readAllBytes(png)
        val hash = sha256(bytes)
        val metadata = ExtractionMapMetadata(
            mapId = ru.lavafrai.svogame.gameMod.svoex.network.EXTRACTION_MAP_ID,
            bounds = bounds,
            imageHash = hash,
            imagePath = png.fileName.toString(),
        )
        ExtractionMapStorage.save(server, metadata)
        progress("Map render saved: $png (${bytes.size} bytes, sha256=$hash)")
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

    private fun resolveColor(state: BlockState): Int {
        val block = state.block
        return when {
            state.isAir -> 0xFF101010.toInt()
            state.`is`(Blocks.WATER) -> 0xFF2D5F9A.toInt()
            state.`is`(Blocks.LAVA) -> 0xFFC85C25.toInt()
            state.`is`(Blocks.GRASS_BLOCK) || state.`is`(Blocks.MOSS_BLOCK) -> 0xFF4F8F3A.toInt()
            block is LeavesBlock -> 0xFF356F32.toInt()
            state.`is`(Blocks.SAND) || state.`is`(Blocks.SANDSTONE) || state.`is`(Blocks.RED_SAND) -> 0xFFCAB66B.toInt()
            state.`is`(Blocks.SNOW_BLOCK) || block is SnowLayerBlock || state.`is`(Blocks.ICE) || state.`is`(Blocks.PACKED_ICE) -> 0xFFE6EEF0.toInt()
            state.`is`(Blocks.STONE) || state.`is`(Blocks.COBBLESTONE) -> 0xFF777777.toInt()
            state.`is`(Blocks.DEEPSLATE) || state.`is`(Blocks.COBBLED_DEEPSLATE) || state.`is`(Blocks.BLACKSTONE) -> 0xFF4B4B52.toInt()
            state.`is`(Blocks.OAK_LOG) || state.`is`(Blocks.SPRUCE_LOG) || state.`is`(Blocks.BIRCH_LOG) || state.`is`(Blocks.JUNGLE_LOG) || state.`is`(Blocks.ACACIA_LOG) || state.`is`(Blocks.DARK_OAK_LOG) -> 0xFF6D4A2E.toInt()
            state.`is`(Blocks.OAK_PLANKS) || state.`is`(Blocks.SPRUCE_PLANKS) || state.`is`(Blocks.BIRCH_PLANKS) || state.`is`(Blocks.JUNGLE_PLANKS) || state.`is`(Blocks.ACACIA_PLANKS) || state.`is`(Blocks.DARK_OAK_PLANKS) -> 0xFF8A623A.toInt()
            state.`is`(Blocks.BRICKS) || state.`is`(Blocks.BRICK_STAIRS) || state.`is`(Blocks.BRICK_SLAB) -> 0xFF8A493D.toInt()
            state.`is`(Blocks.RAIL) || state.`is`(Blocks.POWERED_RAIL) || state.`is`(Blocks.DETECTOR_RAIL) || state.`is`(Blocks.ACTIVATOR_RAIL) -> 0xFFB0B0A0.toInt()
            state.`is`(Blocks.WHITE_CONCRETE) || state.`is`(Blocks.LIGHT_GRAY_CONCRETE) || state.`is`(Blocks.GRAY_CONCRETE) -> 0xFF8E8E8E.toInt()
            state.`is`(Blocks.DIRT) || state.`is`(Blocks.COARSE_DIRT) || state.`is`(Blocks.ROOTED_DIRT) -> 0xFF6E5033.toInt()
            else -> 0xFF686868.toInt()
        }
    }

    private fun shade(argb: Int, heightDelta: Int): Int {
        val delta = (heightDelta * 0.03).coerceIn(-0.15, 0.15)
        val brightness = 0.85 + delta
        val r = (((argb shr 16) and 0xFF) * brightness).toInt().coerceIn(0, 255)
        val g = (((argb shr 8) and 0xFF) * brightness).toInt().coerceIn(0, 255)
        val b = ((argb and 0xFF) * brightness).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
