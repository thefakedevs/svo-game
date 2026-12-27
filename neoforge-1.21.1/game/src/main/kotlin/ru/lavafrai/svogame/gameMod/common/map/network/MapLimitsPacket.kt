package ru.lavafrai.svogame.gameMod.common.map.network

import net.minecraft.network.FriendlyByteBuf
import java.util.UUID

/** X/Z block edges. The right and bottom edges are exclusive, just like EventMapBounds. */
data class MapRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    init { require(left < right && top < bottom) }
    fun contains(x: Int, z: Int) = x in left until right && z in top until bottom

    fun encode(buf: FriendlyByteBuf) {
        buf.writeInt(left)
        buf.writeInt(top)
        buf.writeInt(right)
        buf.writeInt(bottom)
    }

    companion object {
        fun decode(buf: FriendlyByteBuf) = MapRect(buf.readInt(), buf.readInt(), buf.readInt(), buf.readInt())
    }
}

enum class MapFaction { BLUE, RED, GREEN, ATTACK, DEFENSE }

/** An absent inclusion list is unrestricted. An empty slice allows no positions at this height. */
data class SideLimits(
    val faction: MapFaction,
    val bounds: List<MapRect>?,
    val denied: List<MapRect>,
    val bases: List<MapRect>?,
)

data class MapLimits(
    val gameId: UUID,
    val area: MapRect,
    val denied: List<MapRect>,
    val sides: List<SideLimits>,
    val own: MapFaction?,
    val selectable: Boolean,
    val preparing: Boolean,
) {
    init {
        require(sides.size <= 3 && sides.distinctBy { it.faction }.size == sides.size)
        require(own == null || sides.any { it.faction == own })
        require(selectable || sides.all { it.faction == own })
    }
}

/** Sent when permissions, phase or the projected volumes change, independently of moving markers. */
data class MapLimitsPacket(val limits: MapLimits?) {
    fun encode(buf: FriendlyByteBuf) {
        buf.writeBoolean(limits != null)
        val rules = limits ?: return
        fun rects(boxes: List<MapRect>?) {
            buf.writeVarInt(if (boxes == null) 0 else boxes.size + 1)
            boxes?.forEach { it.encode(buf) }
        }
        buf.writeUUID(rules.gameId)
        rules.area.encode(buf)
        rects(rules.denied)
        buf.writeVarInt(rules.sides.size)
        for (side in rules.sides) {
            buf.writeEnum(side.faction)
            rects(side.bounds)
            rects(side.denied)
            rects(side.bases)
        }
        buf.writeBoolean(rules.own != null)
        rules.own?.let(buf::writeEnum)
        buf.writeBoolean(rules.selectable)
        buf.writeBoolean(rules.preparing)
    }

    companion object {
        fun decode(buf: FriendlyByteBuf): MapLimitsPacket {
            if (!buf.readBoolean()) return MapLimitsPacket(null)
            fun rects(): List<MapRect>? {
                val size = buf.readVarInt()
                if (size == 0) return null
                require(size in 1..(buf.readableBytes() / 16 + 1))
                return List(size - 1) { MapRect.decode(buf) }
            }
            val id = buf.readUUID()
            val area = MapRect.decode(buf)
            val denied = requireNotNull(rects())
            val count = buf.readVarInt()
            require(count in 0..3)
            val sides = List(count) {
                SideLimits(buf.readEnum(MapFaction::class.java), rects(), requireNotNull(rects()), rects())
            }
            val own = if (buf.readBoolean()) buf.readEnum(MapFaction::class.java) else null
            return MapLimitsPacket(MapLimits(id, area, denied, sides, own, buf.readBoolean(), buf.readBoolean()))
        }
    }
}
