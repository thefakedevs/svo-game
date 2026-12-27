package ru.lavafrai.svogame.gameMod.common.map

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.logging.LogUtils
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.storage.LevelResource
import ru.lavafrai.svogame.gameMod.common.map.network.COMMON_MAP_ID
import ru.lavafrai.svogame.gameMod.common.map.network.MapDefinitionS2CPacket
import java.nio.ByteBuffer
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.CompletableFuture

data class CommonMapMetadata(
    val mapId: String,
    val mode: MapRenderMode,
    val bounds: EventMapBounds,
    val imageHash: String,
    val imagePath: String,
    val dimension: String = "minecraft:overworld",
) {
    fun toPacket(): MapDefinitionS2CPacket = MapDefinitionS2CPacket(
        mapId = mapId,
        mode = mode.commandName,
        minX = bounds.minX,
        minZ = bounds.minZ,
        maxX = bounds.maxX,
        maxZ = bounds.maxZ,
        imageWidth = bounds.imageWidth,
        imageHeight = bounds.imageHeight,
        imageHash = imageHash,
    )

    companion object {
        fun fallback() = CommonMapMetadata(COMMON_MAP_ID, MapRenderMode.TACTICAL, EventMapBounds.fallback(), "", "")
    }
}

/** Shared validation for server files, client cache files and incoming images. */
internal object MapPng {
    private const val MAX_BYTES = 68 * 1024 * 1024
    val digestPattern = Regex("[0-9a-f]{64}")

    fun maxBytes(bounds: EventMapBounds): Int =
        minOf(MAX_BYTES, bounds.imageWidth * bounds.imageHeight * 4 + 1024 * 1024)

    fun hash(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun checkHeader(bytes: ByteArray, bounds: EventMapBounds) {
        require(bounds.valid() && bytes.size in 33..maxBytes(bounds))
        val header = ByteBuffer.wrap(bytes)
        require(header.getLong(0) == 0x89504E470D0A1A0AuL.toLong())
        require(header.getInt(8) == 13 && header.getInt(12) == 0x49484452)
        require(header.getInt(16) == bounds.imageWidth && header.getInt(20) == bounds.imageHeight)
    }

    fun read(path: Path, bounds: EventMapBounds, expectedHash: String): ByteArray {
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
        val limit = maxBytes(bounds)
        val size = Files.size(path)
        require(size in 33L..limit.toLong())
        val bytes = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(size.toInt()) }
        checkHeader(bytes, bounds)
        require(hash(bytes) == expectedHash)
        return bytes
    }

    fun replace(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

object CommonMapStorage {
    private const val DIRECTORY = "svocraft/maps"
    private const val JSON_NAME = "map.json"
    private const val PNG_NAME = "map.png"
    private val logger = LogUtils.getLogger()
    private val gson = GsonBuilder().setPrettyPrinting().create()

    private class Cache(
        val server: MinecraftServer,
        val metadata: CommonMapMetadata?,
        var image: CompletableFuture<ByteArray?>? = null,
    )

    // Read/written on the server thread. A cache entry includes an absent map.
    private var cache: Cache? = null

    fun directory(server: MinecraftServer): Path = server.getWorldPath(LevelResource.ROOT).resolve(DIRECTORY)
    fun pngPath(server: MinecraftServer): Path = directory(server).resolve(PNG_NAME)
    fun jsonPath(server: MinecraftServer): Path = directory(server).resolve(JSON_NAME)
    fun clear() { cache = null }

    fun loadForClient(server: MinecraftServer): CommonMapMetadata? = load(server)

    fun load(server: MinecraftServer): CommonMapMetadata? {
        cache?.let { if (it.server === server) return it.metadata }
        val metadata = try {
            loadFromPath(jsonPath(server))
        } catch (e: Exception) {
            logger.warn("Cannot load common map metadata", e)
            null
        }
        cache = Cache(server, metadata)
        return metadata
    }

    fun imageBytesAsync(server: MinecraftServer, metadata: CommonMapMetadata): CompletableFuture<ByteArray?> {
        if (metadata.imageHash.isBlank() || metadata != load(server)) return CompletableFuture.completedFuture(null)
        val current = checkNotNull(cache)
        current.image?.let { return it }
        val root = directory(server).toAbsolutePath().normalize()
        return CompletableFuture.supplyAsync<ByteArray?> {
            try {
                val path = root.resolve(metadata.imagePath).normalize()
                require(path.startsWith(root) && path.toRealPath().startsWith(root.toRealPath()))
                MapPng.read(path, metadata.bounds, metadata.imageHash)
            } catch (e: Exception) {
                logger.warn("Cannot read common map image", e)
                null
            }
        }.also { current.image = it }
    }

    internal class Staged(
        val metadata: CommonMapMetadata,
        val bytes: ByteArray,
        val image: Path,
        val json: Path,
    ) : AutoCloseable {
        override fun close() {
            Files.deleteIfExists(image)
            Files.deleteIfExists(json)
        }
    }

    /** Encode, hash and write to sibling temp files off the server thread. */
    internal fun stage(directory: Path, dimension: String, context: MapRenderContext, bytes: ByteArray): Staged {
        MapPng.checkHeader(bytes, context.bounds)
        val metadata = CommonMapMetadata(
            COMMON_MAP_ID, context.mode, context.bounds, MapPng.hash(bytes), PNG_NAME, dimension,
        )
        Files.createDirectories(directory)
        val image = Files.createTempFile(directory, "map-", ".png.tmp")
        try {
            val json = Files.createTempFile(directory, "map-", ".json.tmp")
            try {
                Files.write(image, bytes)
                Files.writeString(json, metadata.toJson())
                return Staged(metadata, bytes, image, json)
            } catch (e: Exception) {
                Files.deleteIfExists(json)
                throw e
            }
        } catch (e: Exception) {
            Files.deleteIfExists(image)
            throw e
        }
    }

    /** Only the active render job may publish. Existing readers keep the previous immutable bytes. */
    internal fun publish(server: MinecraftServer, staged: Staged): CommonMapMetadata = staged.use {
        MapPng.replace(it.image, pngPath(server))
        MapPng.replace(it.json, jsonPath(server))
        cache = Cache(server, it.metadata, CompletableFuture.completedFuture(it.bytes))
        it.metadata
    }

    private fun loadFromPath(json: Path): CommonMapMetadata? {
        if (!Files.isRegularFile(json, LinkOption.NOFOLLOW_LINKS)) return null
        require(Files.size(json) in 2L..16384L)
        val value = JsonParser.parseString(Files.readString(json)).asJsonObject
        fun number(key: String) = value.get(key).asString.toInt()
        fun string(key: String) = value.get(key)?.asString
        val bounds = EventMapBounds(
            number("minX"), number("minZ"), number("maxX"), number("maxZ"), number("imageWidth"), number("imageHeight"),
        )
        val mapId = string("mapId") ?: COMMON_MAP_ID
        val hash = string("imageHash").orEmpty().lowercase()
        val dimension = string("dimension") ?: "minecraft:overworld"
        require(bounds.valid() && mapId.isNotBlank() && mapId.length <= 128)
        require(hash.isEmpty() || hash.matches(MapPng.digestPattern))
        require(ResourceLocation.tryParse(dimension) != null)
        return CommonMapMetadata(
            mapId, string("mode")?.let(MapRenderMode::fromCommand) ?: MapRenderMode.TACTICAL,
            bounds, hash, string("imagePath").orEmpty().ifBlank { PNG_NAME }, dimension,
        )
    }

    private fun CommonMapMetadata.toJson(): String = gson.toJson(JsonObject().apply {
        addProperty("mapId", mapId)
        addProperty("mode", mode.commandName)
        addProperty("minX", bounds.minX)
        addProperty("minZ", bounds.minZ)
        addProperty("maxX", bounds.maxX)
        addProperty("maxZ", bounds.maxZ)
        addProperty("imageWidth", bounds.imageWidth)
        addProperty("imageHeight", bounds.imageHeight)
        addProperty("imageHash", imageHash)
        addProperty("imagePath", imagePath)
        addProperty("dimension", dimension)
    })
}
