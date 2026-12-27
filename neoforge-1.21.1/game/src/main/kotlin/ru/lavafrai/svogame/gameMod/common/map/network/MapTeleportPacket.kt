package ru.lavafrai.svogame.gameMod.common.map.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.network.PacketDistributor
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.common.map.MapTeleportServer

/** The client may pick a column on its current map. It cannot pick the player, world or Y. */
data class MapTeleportRequest(val session: Long, val x: Int, val z: Int) : CustomPacketPayload {
    override fun type() = TYPE

    companion object {
        val TYPE = CustomPacketPayload.Type<MapTeleportRequest>(
            ResourceLocation.fromNamespaceAndPath(SvoGameIds.MOD_ID, "map_teleport"))
        private val codec = StreamCodec.of<RegistryFriendlyByteBuf, MapTeleportRequest>(
            { buf, p -> buf.writeLong(p.session).writeInt(p.x).writeInt(p.z) },
            { buf -> MapTeleportRequest(buf.readLong(), buf.readInt(), buf.readInt()) },
        )

        fun register(event: RegisterPayloadHandlersEvent) {
            val registrar = event.registrar("1").optional()
            registrar.playToServer(TYPE, codec) { packet, ctx ->
                MapTeleportServer.request(ctx.player() as ServerPlayer, packet)
            }
            registrar.playToClient(MapTeleportReply.TYPE, MapTeleportReply.codec) { packet, _ ->
                MapTeleportReply.onClient(packet)
            }
        }
    }
}

enum class MapTeleportStatus { ENABLE, REVOKE, ARRIVED, UNSAFE, UNAVAILABLE, WAIT }

data class MapTeleportReply(val session: Long, val status: MapTeleportStatus) : CustomPacketPayload {
    override fun type() = TYPE

    fun send(player: ServerPlayer) {
        if (player.connection.hasChannel(TYPE)) PacketDistributor.sendToPlayer(player, this)
    }

    companion object {
        val TYPE = CustomPacketPayload.Type<MapTeleportReply>(
            ResourceLocation.fromNamespaceAndPath(SvoGameIds.MOD_ID, "map_teleport_status"))
        internal val codec = StreamCodec.of<RegistryFriendlyByteBuf, MapTeleportReply>(
            { buf, p ->
                buf.writeLong(p.session)
                buf.writeEnum(p.status)
            },
            { buf -> MapTeleportReply(buf.readLong(), buf.readEnum(MapTeleportStatus::class.java)) },
        )
        var onClient: (MapTeleportReply) -> Unit = {}
    }
}
