package ru.lavafrai.svogame.gameMod.svoex.network

import net.minecraft.network.FriendlyByteBuf
import ru.lavafrai.svogame.gameMod.svoex.map.EventMapBounds
import ru.lavafrai.svogame.gameMod.svoex.map.ExtractionMarkerType
import java.util.UUID

data class MapDefinitionS2CPacket(
    val mapId: String,
    val mode: String,
    val minX: Int,
    val minZ: Int,
    val maxX: Int,
    val maxZ: Int,
    val imageWidth: Int,
    val imageHeight: Int,
    val imageHash: String,
) {
    val bounds: EventMapBounds get() = EventMapBounds(minX, minZ, maxX, maxZ, imageWidth, imageHeight)

    fun encode(buffer: FriendlyByteBuf) {
        buffer.writeUtf(mapId)
        buffer.writeUtf(mode)
        buffer.writeInt(minX)
        buffer.writeInt(minZ)
        buffer.writeInt(maxX)
        buffer.writeInt(maxZ)
        buffer.writeInt(imageWidth)
        buffer.writeInt(imageHeight)
        buffer.writeUtf(imageHash)
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): MapDefinitionS2CPacket = MapDefinitionS2CPacket(
            mapId = buffer.readUtf(),
            mode = buffer.readUtf(),
            minX = buffer.readInt(),
            minZ = buffer.readInt(),
            maxX = buffer.readInt(),
            maxZ = buffer.readInt(),
            imageWidth = buffer.readInt(),
            imageHeight = buffer.readInt(),
            imageHash = buffer.readUtf(),
        )
    }
}

data class ExtractionPointDto(
    val type: ExtractionMarkerType,
    val id: UUID,
    val name: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val active: Boolean,
) {
    fun encode(buffer: FriendlyByteBuf) {
        buffer.writeEnum(type)
        buffer.writeUUID(id)
        buffer.writeUtf(name)
        buffer.writeDouble(x)
        buffer.writeDouble(y)
        buffer.writeDouble(z)
        buffer.writeBoolean(active)
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): ExtractionPointDto = ExtractionPointDto(
            type = buffer.readEnum(ExtractionMarkerType::class.java),
            id = buffer.readUUID(),
            name = buffer.readUtf(),
            x = buffer.readDouble(),
            y = buffer.readDouble(),
            z = buffer.readDouble(),
            active = buffer.readBoolean(),
        )
    }
}

data class ExtractionMarkersS2CPacket(
    val finalPhase: Boolean,
    val points: List<ExtractionPointDto>,
) {
    fun encode(buffer: FriendlyByteBuf) {
        buffer.writeBoolean(finalPhase)
        buffer.writeVarInt(points.size)
        points.forEach { it.encode(buffer) }
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): ExtractionMarkersS2CPacket {
            val finalPhase = buffer.readBoolean()
            val size = buffer.readVarInt()
            val points = List(size) { ExtractionPointDto.decode(buffer) }
            return ExtractionMarkersS2CPacket(finalPhase, points)
        }
    }
}

data class MapImageBeginS2CPacket(
    val mapId: String,
    val imageHash: String,
    val totalSize: Int,
) {
    fun encode(buffer: FriendlyByteBuf) {
        buffer.writeUtf(mapId)
        buffer.writeUtf(imageHash)
        buffer.writeVarInt(totalSize)
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): MapImageBeginS2CPacket = MapImageBeginS2CPacket(
            mapId = buffer.readUtf(),
            imageHash = buffer.readUtf(),
            totalSize = buffer.readVarInt(),
        )
    }
}

data class MapImageChunkS2CPacket(
    val mapId: String,
    val imageHash: String,
    val offset: Int,
    val bytes: ByteArray,
) {
    fun encode(buffer: FriendlyByteBuf) {
        buffer.writeUtf(mapId)
        buffer.writeUtf(imageHash)
        buffer.writeVarInt(offset)
        buffer.writeByteArray(bytes)
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): MapImageChunkS2CPacket = MapImageChunkS2CPacket(
            mapId = buffer.readUtf(),
            imageHash = buffer.readUtf(),
            offset = buffer.readVarInt(),
            bytes = buffer.readByteArray(MAX_CHUNK_BYTES),
        )
    }
}

data class MapImageEndS2CPacket(
    val mapId: String,
    val imageHash: String,
) {
    fun encode(buffer: FriendlyByteBuf) {
        buffer.writeUtf(mapId)
        buffer.writeUtf(imageHash)
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): MapImageEndS2CPacket = MapImageEndS2CPacket(
            mapId = buffer.readUtf(),
            imageHash = buffer.readUtf(),
        )
    }
}

const val EXTRACTION_MAP_ID: String = "extraction"
const val MAP_IMAGE_CHUNK_SIZE: Int = 24 * 1024
private const val MAX_CHUNK_BYTES: Int = 32 * 1024
