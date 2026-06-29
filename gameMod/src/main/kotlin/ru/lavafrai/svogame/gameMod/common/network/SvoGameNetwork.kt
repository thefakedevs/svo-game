package ru.lavafrai.svogame.gameMod.common.network

import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.network.NetworkDirection
import net.minecraftforge.network.NetworkRegistry
import net.minecraftforge.network.PacketDistributor
import net.minecraftforge.network.simple.SimpleChannel
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import java.util.function.Supplier

/** Generic Forge packet channel. Mode packages register and own their packet contracts. */
object SvoGameNetwork {
    private const val PROTOCOL_VERSION = "1"
    private val channel: SimpleChannel = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.fromNamespaceAndPath(SvoGameIds.MOD_ID, "main"))
        .networkProtocolVersion { PROTOCOL_VERSION }
        .clientAcceptedVersions { version -> version == PROTOCOL_VERSION }
        .serverAcceptedVersions { version -> version == PROTOCOL_VERSION }
        .simpleChannel()

    private var nextPacketId: Int = 0
    private var initialized: Boolean = false

    @Synchronized
    fun register() {
        initialized = true
    }

    @Synchronized
    fun <T : Any> registerClientbound(
        type: Class<T>,
        encode: (T, FriendlyByteBuf) -> Unit,
        decode: (FriendlyByteBuf) -> T,
        handleClient: (T) -> Unit,
    ) {
        check(initialized) { "Register the shared packet channel before mode packets" }
        channel.messageBuilder(type, nextPacketId++, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(encode)
            .decoder(decode)
            .consumerMainThread { message, contextSupplier ->
                val context = contextSupplier.get()
                context.enqueueWork { handleClient(message) }
                context.setPacketHandled(true)
            }
            .add()
    }

    @Synchronized
    fun <T : Any> registerServerbound(
        type: Class<T>,
        encode: (T, FriendlyByteBuf) -> Unit,
        decode: (FriendlyByteBuf) -> T,
        handleServer: (T, ServerPlayer) -> Unit,
    ) {
        check(initialized) { "Register the shared packet channel before mode packets" }
        channel.messageBuilder(type, nextPacketId++, NetworkDirection.PLAY_TO_SERVER)
            .encoder(encode)
            .decoder(decode)
            .consumerMainThread { message, contextSupplier ->
                val context = contextSupplier.get()
                val sender = context.sender
                context.enqueueWork {
                    if (sender != null) handleServer(message, sender)
                }
                context.setPacketHandled(true)
            }
            .add()
    }

    fun sendToPlayer(player: ServerPlayer, packet: Any) {
        channel.send(PacketDistributor.PLAYER.with(Supplier { player }), packet)
    }

    fun sendToServer(packet: Any) {
        channel.sendToServer(packet)
    }
}
