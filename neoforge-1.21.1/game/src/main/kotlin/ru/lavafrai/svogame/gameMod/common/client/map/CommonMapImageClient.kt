package ru.lavafrai.svogame.gameMod.common.client.map

import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.common.map.EventMapBounds
import ru.lavafrai.svogame.gameMod.common.map.MapPng
import ru.lavafrai.svogame.gameMod.common.map.network.CommonMapNetwork
import ru.lavafrai.svogame.gameMod.common.map.network.MapImageBeginS2CPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapImageChunkS2CPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapImageEndS2CPacket
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

object CommonMapImageClient {
    private class Request(val id: String, val hash: String, val bounds: EventMapBounds, val file: Path) {
        var requested = false
        fun matches(mapId: String, imageHash: String) = mapId == id && imageHash == hash
    }

    private class Transfer(size: Int) {
        val bytes = ByteArray(size)
        var received = 0
    }

    // Only the client thread changes request, transfer or texture state.
    private var request: Request? = null
    private var transfer: Transfer? = null
    private val unsafeFileChar = Regex("[^a-zA-Z0-9_-]")

    private fun status(key: String, vararg args: Any) {
        CommonMapClientState.mapLoadStatus = Component.translatable("svocraft.map.image.$key", *args).string
    }

    fun reset() {
        request = null
        transfer = null
        CommonMapClientState.mapTexture?.let(Minecraft.getInstance().textureManager::release)
        CommonMapClientState.mapTexture = null
        CommonMapClientState.mapImageHash = null
    }

    private fun fail() {
        request = null
        transfer = null
        CommonMapClientState.mapImageHash = null
        status("invalid")
    }

    private fun filePart(value: String) = value.take(48).replace(unsafeFileChar, "_")

    private fun cachePath(mapId: String, mode: String, hash: String): Path = Minecraft.getInstance().gameDirectory.toPath()
        .resolve("svocraft")
        .resolve("map_cache")
        .resolve("${filePart(mapId)}_${filePart(mode)}_$hash.png")

    fun loadCached(mapId: String, mode: String, hash: String) {
        val bounds = CommonMapClientState.bounds
        if (!bounds.valid() || !hash.matches(MapPng.digestPattern)) return fail()
        val current = Request(mapId, hash, bounds, cachePath(mapId, mode, hash))
        request = current
        transfer = null
        status("waiting")
        val client = Minecraft.getInstance()
        CompletableFuture.supplyAsync<NativeImage?> {
            runCatching { decode(MapPng.read(current.file, bounds, hash)) }.getOrNull()
        }.thenAcceptAsync({ image ->
            when {
                current !== request -> image?.close()
                image != null -> install(current, image, "cached")
                client.connection == null -> fail()
                else -> {
                    current.requested = true
                    CommonMapNetwork.requestImage(mapId, hash)
                    watchProgress(current, 0)
                }
            }
        }, client)
    }

    private fun watchProgress(current: Request, received: Int) {
        val client = Minecraft.getInstance()
        CompletableFuture.delayedExecutor(45, TimeUnit.SECONDS, client).execute {
            if (request === current && current.requested) {
                val count = transfer?.received ?: 0
                if (count > received) watchProgress(current, count) else fail()
            }
        }
    }

    fun begin(packet: MapImageBeginS2CPacket) {
        val current = request ?: return
        if (!current.requested || !current.matches(packet.mapId, packet.imageHash)) return
        if (transfer != null || packet.totalSize !in 33..MapPng.maxBytes(current.bounds)) return fail()
        transfer = Transfer(packet.totalSize)
        status("downloading", 0)
    }

    fun chunk(packet: MapImageChunkS2CPacket) {
        val active = transfer ?: return
        if (request?.matches(packet.mapId, packet.imageHash) != true) return
        // NeoForge guarantees ordered delivery. Reject gaps, overlaps and empty chunks.
        if (packet.offset != active.received || packet.bytes.isEmpty() ||
            packet.bytes.size > active.bytes.size - active.received) return fail()
        val previous = active.received * 100L / active.bytes.size
        packet.bytes.copyInto(active.bytes, active.received)
        active.received += packet.bytes.size
        val percent = active.received * 100L / active.bytes.size
        if (percent != previous) status("downloading", percent)
    }

    fun end(packet: MapImageEndS2CPacket) {
        val current = request ?: return
        if (!current.matches(packet.mapId, packet.imageHash) || !current.requested) return
        val active = transfer ?: return fail()
        transfer = null
        current.requested = false
        if (active.received != active.bytes.size) return fail()
        val client = Minecraft.getInstance()
        CompletableFuture.supplyAsync<NativeImage?> {
            runCatching {
                MapPng.checkHeader(active.bytes, current.bounds)
                require(MapPng.hash(active.bytes) == current.hash)
                val image = decode(active.bytes)
                // Installing a valid texture does not depend on the cache being writable.
                runCatching { store(current.file, active.bytes) }
                image
            }.getOrNull()
        }.thenAcceptAsync({ image ->
            when {
                current !== request -> image?.close()
                image == null -> fail()
                else -> install(current, image, "loaded")
            }
        }, client)
    }

    // The byte[] overload allocates on LWJGL's small thread-local MemoryStack.
    private fun decode(bytes: ByteArray): NativeImage = NativeImage.read(ByteArrayInputStream(bytes))

    private fun store(path: Path, bytes: ByteArray) {
        Files.createDirectories(path.parent)
        val temp = Files.createTempFile(path.parent, "map-", ".tmp")
        try {
            Files.write(temp, bytes)
            MapPng.replace(temp, path)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun install(current: Request, image: NativeImage, key: String) {
        val location = ResourceLocation.fromNamespaceAndPath(SvoGameIds.MOD_ID, "dynamic_map/${current.hash}")
        try {
            require(image.width == current.bounds.imageWidth && image.height == current.bounds.imageHeight)
            val texture = DynamicTexture(image)
            try {
                Minecraft.getInstance().textureManager.register(location, texture)
            } catch (e: Exception) {
                texture.close()
                throw e
            }
        } catch (_: Exception) {
            image.close()
            return fail()
        }
        request = null
        CommonMapClientState.mapTexture = location
        CommonMapClientState.mapImageHash = current.hash
        status(key)
    }
}
