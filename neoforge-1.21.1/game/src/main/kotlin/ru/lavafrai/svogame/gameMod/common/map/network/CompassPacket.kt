package ru.lavafrai.svogame.gameMod.common.map.network

import net.minecraft.Util
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.common.map.CompassServer
import ru.lavafrai.svogame.gameMod.common.map.MapPinLifetime
import java.util.UUID

enum class CompassKind { FLAG, EVACUATION, PERSONAL, WOUNDED }

data class CompassPin(val id: UUID, val lifetime: MapPinLifetime)

data class CompassPoint(val kind: CompassKind, val x: Double, val z: Double, val pin: CompassPin? = null) {
    init {
        require(x.isFinite() && z.isFinite())
        require((kind == CompassKind.PERSONAL) == (pin != null))
    }

    fun distanceSquared(px: Double, pz: Double) = (x - px) * (x - px) + (z - pz) * (z - pz)
}

/** A scoped, optional HUD update. No player names, player identifiers, rosters or future destinations. */
data class CompassPacket(
    val match: UUID?,
    val dimension: String = "",
    val points: List<CompassPoint> = emptyList(),
) : CustomPacketPayload {
    override fun type() = TYPE

    fun encode(buf: FriendlyByteBuf, now: Long = Util.getMillis()) {
        buf.writeBoolean(match != null)
        if (match == null) return
        buf.writeUUID(match)
        buf.writeUtf(dimension, 256)
        require(points.size <= MAX_POINTS)
        buf.writeVarInt(points.size)
        for (point in points) {
            buf.writeEnum(point.kind)
            buf.writeDouble(point.x)
            buf.writeDouble(point.z)
            val pin = point.pin ?: continue
            buf.writeUUID(pin.id)
            buf.writeVarLong((pin.lifetime.expiresAtMillis - now).coerceAtLeast(0))
            buf.writeVarLong(pin.lifetime.fadeMillis)
        }
    }

    companion object {
        const val VISIBLE = 4
        const val HELP_RADIUS = 50
        private const val MAX_POINTS = VISIBLE * 2 + 1
        private const val MAX_MILLIS = Int.MAX_VALUE * 1000L
        val CLEAR = CompassPacket(null)
        val TYPE = CustomPacketPayload.Type<CompassPacket>(
            ResourceLocation.fromNamespaceAndPath(SvoGameIds.MOD_ID, "compass"))
        var client: (CompassPacket) -> Unit = {}

        fun decode(buf: FriendlyByteBuf, now: Long = Util.getMillis()): CompassPacket {
            if (!buf.readBoolean()) return CLEAR
            val match = buf.readUUID()
            val dimension = buf.readUtf(256)
            val count = buf.readVarInt()
            require(count in 0..MAX_POINTS)
            val points = List(count) {
                val kind = buf.readEnum(CompassKind::class.java)
                val x = buf.readDouble()
                val z = buf.readDouble()
                val pin = if (kind == CompassKind.PERSONAL) {
                    val id = buf.readUUID()
                    val remaining = buf.readVarLong()
                    val fade = buf.readVarLong()
                    require(remaining in 0..MAX_MILLIS && fade in 1..MAX_MILLIS)
                    CompassPin(id, MapPinLifetime(now + remaining, fade))
                } else null
                CompassPoint(kind, x, z, pin)
            }
            return CompassPacket(match, dimension, points)
        }

        fun register(event: RegisterPayloadHandlersEvent) {
            val codec = StreamCodec.of<RegistryFriendlyByteBuf, CompassPacket>(
                { buf, packet -> packet.encode(buf) }, { buf -> decode(buf) })
            event.registrar("1").optional()
                .playToClient(TYPE, codec) { packet, _ -> client(packet) }
                .playToServer(QuickPinRequest.TYPE, StreamCodec.unit(QuickPinRequest)) { _, context ->
                    CompassServer.quickPin(context.player() as ServerPlayer)
                }
        }
    }
}

/** Empty request. The server determines the hit from the sender's eyes. */
object QuickPinRequest : CustomPacketPayload {
    val TYPE = CustomPacketPayload.Type<QuickPinRequest>(
        ResourceLocation.fromNamespaceAndPath(SvoGameIds.MOD_ID, "quick_pin"))
    override fun type() = TYPE
}
