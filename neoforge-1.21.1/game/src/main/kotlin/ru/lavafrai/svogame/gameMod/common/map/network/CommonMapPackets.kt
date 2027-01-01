package ru.lavafrai.svogame.gameMod.common.map.network

import net.minecraft.network.FriendlyByteBuf
import net.minecraft.Util
import ru.lavafrai.svogame.gameMod.common.map.MapPinLifetime
import ru.lavafrai.svogame.gameMod.common.map.EventMapBounds
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerType
import ru.lavafrai.svogame.gameMod.common.map.MapUnitSide
import java.util.UUID
import ru.lavafrai.svogame.gameMod.shared.api.MapZone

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

data class MapMarkerDto(
    val type: CommonMapMarkerType,
    val id: UUID,
    val name: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val active: Boolean,
    val ownerUuid: UUID? = null,
    val lifetime: MapPinLifetime? = null,
    val side: MapUnitSide = MapUnitSide.FRIENDLY,
    val crew: List<String> = emptyList(),
) {
    fun encode(buffer: FriendlyByteBuf, now: Long = Util.getMillis(), extended: Boolean = false) {
        buffer.writeEnum(type)
        buffer.writeUUID(id)
        buffer.writeUtf(name)
        buffer.writeDouble(x)
        buffer.writeDouble(y)
        buffer.writeDouble(z)
        buffer.writeBoolean(active)
        buffer.writeBoolean(ownerUuid != null)
        ownerUuid?.let(buffer::writeUUID)
        if (extended || type == CommonMapMarkerType.TEAMMATE || type == CommonMapMarkerType.VEHICLE) buffer.writeEnum(side)
        if (type == CommonMapMarkerType.VEHICLE) {
            require(crew.size <= MAX_CREW)
            buffer.writeVarInt(crew.size)
            crew.forEach { buffer.writeUtf(it, 64) }
        }
        if (type == CommonMapMarkerType.PLAYER_MARKER) {
            buffer.writeVarLong(lifetime?.fadeMillis ?: 0L)
            lifetime?.let { buffer.writeVarLong((it.expiresAtMillis - now).coerceAtLeast(0L)) }
        }
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf, now: Long = Util.getMillis(), extended: Boolean = false): MapMarkerDto {
            val type = buffer.readEnum(CommonMapMarkerType::class.java)
            val id = buffer.readUUID()
            val name = buffer.readUtf()
            val x = buffer.readDouble()
            val y = buffer.readDouble()
            val z = buffer.readDouble()
            val active = buffer.readBoolean()
            val ownerUuid = if (buffer.readBoolean()) buffer.readUUID() else null
            val side = if (extended || type == CommonMapMarkerType.TEAMMATE || type == CommonMapMarkerType.VEHICLE)
                buffer.readEnum(MapUnitSide::class.java) else MapUnitSide.FRIENDLY
            val crew = if (type == CommonMapMarkerType.VEHICLE) {
                val count = buffer.readVarInt()
                require(count in 0..MAX_CREW)
                List(count) { buffer.readUtf(64) }
            } else emptyList()
            val fade = if (type == CommonMapMarkerType.PLAYER_MARKER) buffer.readVarLong() else 0L
            require(fade in 0L..MAX_MILLIS)
            val lifetime = if (fade == 0L) null else {
                val remaining = buffer.readVarLong()
                require(remaining in 0L..MAX_MILLIS)
                MapPinLifetime(now + remaining, fade)
            }
            return MapMarkerDto(type, id, name, x, y, z, active, ownerUuid, lifetime, side, crew)
        }

        private const val MAX_MILLIS = Int.MAX_VALUE * 1000L
        const val MAX_CREW = 128
    }
}

data class MapMarkersS2CPacket(
    val markers: List<MapMarkerDto>,
    val showTeammates: Boolean = true,
    val allowMarkers: Boolean = true,
    val syncTeamMarkers: Boolean = true,
    val zone: MapZone? = null,
    val observing: Boolean = false,
) {
    fun encode(buffer: FriendlyByteBuf, extended: Boolean = false) {
        require(markers.size <= MAX_MARKERS)
        buffer.writeVarInt(markers.size)
        val now = Util.getMillis()
        markers.forEach { it.encode(buffer, now, extended) }
        buffer.writeBoolean(showTeammates)
        buffer.writeBoolean(allowMarkers)
        buffer.writeBoolean(syncTeamMarkers)
        buffer.writeBoolean(zone != null)
        zone?.encode(buffer)
        buffer.writeBoolean(observing)
    }

    companion object {
        const val MAX_MARKERS = 4096
        fun empty(): MapMarkersS2CPacket = MapMarkersS2CPacket(emptyList())

        fun decode(buffer: FriendlyByteBuf, extended: Boolean = false): MapMarkersS2CPacket {
            val size = buffer.readVarInt()
            require(size in 0..MAX_MARKERS)
            val now = Util.getMillis()
            val markers = List(size) { MapMarkerDto.decode(buffer, now, extended) }
            return MapMarkersS2CPacket(
                markers, buffer.readBoolean(), buffer.readBoolean(), buffer.readBoolean(),
                if (buffer.readBoolean()) readZone(buffer) else null, buffer.readBoolean()
            )
        }
    }

    fun forLegacyClient(): MapMarkersS2CPacket = copy(markers = markers.mapNotNull {
        when (it.type) {
            CommonMapMarkerType.BASE -> null
            CommonMapMarkerType.WOUNDED -> it.copy(type = CommonMapMarkerType.TEAMMATE)
            else -> it
        }
    })
}

/** Optional channel. The original packet keeps its wire format for existing clients. */
internal data class MapMarkersV2S2CPacket(val snapshot: MapMarkersS2CPacket)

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

data class SetPlayerMapMarkerC2SPacket(
    val mapId: String,
    val x: Double,
    val z: Double,
) {
    fun encode(buffer: FriendlyByteBuf) {
        buffer.writeUtf(mapId)
        buffer.writeDouble(x)
        buffer.writeDouble(z)
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): SetPlayerMapMarkerC2SPacket = SetPlayerMapMarkerC2SPacket(
            mapId = buffer.readUtf(128),
            x = buffer.readDouble(),
            z = buffer.readDouble(),
        )
    }
}

data class RemovePlayerMapMarkerC2SPacket(
    val mapId: String,
) {
    fun encode(buffer: FriendlyByteBuf) {
        buffer.writeUtf(mapId)
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): RemovePlayerMapMarkerC2SPacket = RemovePlayerMapMarkerC2SPacket(
            mapId = buffer.readUtf(128),
        )
    }
}

private fun MapZone.encode(buf: FriendlyByteBuf) {
    buf.writeDouble(areaX).writeDouble(areaZ).writeDouble(areaSize)
    buf.writeDouble(triggerX).writeDouble(triggerZ).writeDouble(triggerSize)
}

private fun readZone(buf: FriendlyByteBuf) = MapZone(
    buf.readDouble(), buf.readDouble(), buf.readDouble(),
    buf.readDouble(), buf.readDouble(), buf.readDouble()
)

class CloseMapC2SPacket

data class RequestMapImageC2SPacket(val mapId: String, val imageHash: String)

const val COMMON_MAP_ID: String = "event"
const val MAP_IMAGE_CHUNK_SIZE: Int = 24 * 1024
private const val MAX_CHUNK_BYTES: Int = 32 * 1024
