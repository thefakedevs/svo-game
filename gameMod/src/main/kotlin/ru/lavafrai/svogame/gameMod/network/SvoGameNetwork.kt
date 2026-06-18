package ru.lavafrai.svogame.gameMod.network

import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.fml.loading.FMLEnvironment
import net.minecraftforge.network.NetworkDirection
import net.minecraftforge.network.NetworkEvent
import net.minecraftforge.network.NetworkRegistry
import net.minecraftforge.network.PacketDistributor
import net.minecraftforge.network.simple.SimpleChannel
import ru.lavafrai.svogame.gameMod.SvoGameMod
import ru.lavafrai.svogame.gameMod.client.CtfBoundaryHud
import java.util.function.Supplier

object SvoGameNetwork {
    private const val PROTOCOL_VERSION = "1"

    private val channel: SimpleChannel = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.fromNamespaceAndPath(SvoGameMod.MOD_ID, "main"))
        .networkProtocolVersion { PROTOCOL_VERSION }
        .clientAcceptedVersions { version -> version == PROTOCOL_VERSION }
        .serverAcceptedVersions { version -> version == PROTOCOL_VERSION }
        .simpleChannel()

    private var nextPacketId: Int = 0
    private var registered: Boolean = false

    @Synchronized
    fun register() {
        if (registered) return

        channel.messageBuilder(CtfBoundaryStatePacket::class.java, nextPacketId++, NetworkDirection.PLAY_TO_CLIENT)
            .encoder { message, buffer -> message.encode(buffer) }
            .decoder { buffer -> CtfBoundaryStatePacket.decode(buffer) }
            .consumerMainThread { message, context -> CtfBoundaryStatePacket.handle(message, context) }
            .add()

        registered = true
    }

    fun sendToPlayer(player: ServerPlayer, packet: CtfBoundaryStatePacket) {
        channel.send(PacketDistributor.PLAYER.with(Supplier { player }), packet)
    }
}

data class CtfBoundaryStatePacket(
    val active: Boolean,
    val remainingMillis: Long,
    val totalMillis: Long,
    val outsideElapsedMillis: Long,
) {
    fun encode(buffer: FriendlyByteBuf) {
        buffer.writeBoolean(active)
        buffer.writeLong(remainingMillis)
        buffer.writeLong(totalMillis)
        buffer.writeLong(outsideElapsedMillis)
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): CtfBoundaryStatePacket {
            return CtfBoundaryStatePacket(
                active = buffer.readBoolean(),
                remainingMillis = buffer.readLong(),
                totalMillis = buffer.readLong(),
                outsideElapsedMillis = buffer.readLong(),
            )
        }

        fun handle(message: CtfBoundaryStatePacket, contextSupplier: Supplier<NetworkEvent.Context>) {
            val context = contextSupplier.get()
            context.enqueueWork {
                if (FMLEnvironment.dist == Dist.CLIENT) {
                    CtfBoundaryHud.update(message)
                }
            }
            context.setPacketHandled(true)
        }
    }
}
