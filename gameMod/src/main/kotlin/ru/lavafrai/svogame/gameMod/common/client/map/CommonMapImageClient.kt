package ru.lavafrai.svogame.gameMod.common.client.map

import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.ResourceLocation
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.common.map.network.MapImageBeginS2CPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapImageChunkS2CPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapImageEndS2CPacket
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

object CommonMapImageClient {
    private data class Transfer(
        val mapId: String,
        val imageHash: String,
        val totalSize: Int,
        val bytes: ByteArray,
    )

    private var transfer: Transfer? = null

    fun cachePath(mapId: String, mode: String, hash: String): Path = Minecraft.getInstance().gameDirectory.toPath()
        .resolve("svocraft")
        .resolve("map_cache")
        .resolve("${mapId}_${mode}_$hash.png")

    fun loadCached(mapId: String, mode: String, hash: String): Boolean {
        if (hash.isBlank()) return false
        val path = cachePath(mapId, mode, hash)
        if (!Files.isRegularFile(path)) return false
        return runCatching {
            val bytes = Files.readAllBytes(path)
            if (sha256(bytes) != hash) return false
            installTexture(hash, bytes)
            CommonMapClientState.mapImageHash = hash
            CommonMapClientState.mapLoadStatus = "Map loaded from cache"
            true
        }.getOrDefault(false)
    }

    fun begin(packet: MapImageBeginS2CPacket) {
        if (packet.imageHash.isBlank() || packet.totalSize <= 0) return
        if (CommonMapClientState.mapImageHash == packet.imageHash && CommonMapClientState.mapTexture != null) return
        transfer = Transfer(packet.mapId, packet.imageHash, packet.totalSize, ByteArray(packet.totalSize))
        CommonMapClientState.mapLoadStatus = "Downloading map: 0/${packet.totalSize} bytes"
    }

    fun chunk(packet: MapImageChunkS2CPacket) {
        val current = transfer ?: return
        if (current.mapId != packet.mapId || current.imageHash != packet.imageHash) return
        if (packet.offset < 0 || packet.offset + packet.bytes.size > current.totalSize) return
        packet.bytes.copyInto(current.bytes, packet.offset)
        CommonMapClientState.mapLoadStatus = "Downloading map: ${packet.offset + packet.bytes.size}/${current.totalSize} bytes"
    }

    fun end(packet: MapImageEndS2CPacket) {
        val current = transfer ?: return
        transfer = null
        if (current.mapId != packet.mapId || current.imageHash != packet.imageHash) return
        val actualHash = sha256(current.bytes)
        if (actualHash != current.imageHash) {
            CommonMapClientState.mapLoadStatus = "Map download failed: hash mismatch"
            return
        }
        val mode = CommonMapClientState.mapMode
        Files.createDirectories(cachePath(current.mapId, mode, current.imageHash).parent)
        Files.write(cachePath(current.mapId, mode, current.imageHash), current.bytes)
        installTexture(current.imageHash, current.bytes)
        CommonMapClientState.mapImageHash = current.imageHash
        CommonMapClientState.mapLoadStatus = "Map loaded"
    }

    private fun installTexture(hash: String, bytes: ByteArray) {
        val image = NativeImage.read(ByteArrayInputStream(bytes))
        val texture = DynamicTexture(image)
        val location = ResourceLocation.fromNamespaceAndPath(SvoGameIds.MOD_ID, "dynamic_map/${hash.take(24)}")
        Minecraft.getInstance().textureManager.register(location, texture)
        CommonMapClientState.mapTexture = location
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
