package ru.lavafrai.svogame.gameMod.common.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import net.neoforged.fml.ModList
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import ru.lavafrai.svogame.shared.pictures.PictureWire

/** Negotiated by NeoForge on both ends. Velocity terminates requests before the backend. */
internal class PicturePacket(val bytes: ByteArray) : CustomPacketPayload {
    override fun type() = TYPE

    companion object {
        // SvoLobby owns this channel and its packet codec on both sides when installed.
        val ownedByGame = !ModList.get().isLoaded("svolobby")
        val TYPE = CustomPacketPayload.Type<PicturePacket>(ResourceLocation.parse(PictureWire.CHANNEL))
        var onClient: (ByteArray) -> Unit = {}

        // Raw plugin-message payload. A ByteArray length prefix here would change the Velocity wire format.
        private val codec = StreamCodec.of<RegistryFriendlyByteBuf, PicturePacket>(
            { buf, packet -> buf.writeBytes(packet.bytes) },
            { buf ->
                val length = buf.readableBytes()
                require(length in 1..PictureWire.MAX_PACKET) { "Invalid lobby picture packet size" }
                PicturePacket(ByteArray(length).also { buf.readBytes(it) })
            },
        )

        fun register(event: RegisterPayloadHandlersEvent) {
            if (!ownedByGame) return
            event.registrar("1").optional().playBidirectional(TYPE, codec) { packet, context ->
                if (context.flow() == PacketFlow.CLIENTBOUND) onClient(packet.bytes)
            }
        }
    }
}
