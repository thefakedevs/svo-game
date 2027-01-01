package ru.lavafrai.svogame.gameMod.common.network

import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.network.PacketDistributor
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import net.neoforged.neoforge.network.handling.IPayloadContext
import net.neoforged.neoforge.network.registration.PayloadRegistrar
import ru.lavafrai.svogame.gameMod.common.SvoGameIds

/** Each mode owns its DTO and codec. NeoForge runs these handlers on the game thread. */
object SvoGameNetwork {
    private class Payload<T : Any>(
        val key: CustomPacketPayload.Type<Payload<T>>,
        val value: T,
    ) : CustomPacketPayload {
        override fun type() = key
    }

    private val registrations = mutableListOf<(PayloadRegistrar) -> Unit>()
    private val clientbound = mutableMapOf<Class<*>, (Any) -> CustomPacketPayload>()
    private val serverbound = mutableMapOf<Class<*>, (Any) -> CustomPacketPayload>()

    fun register(modBus: IEventBus) {
        modBus.addListener<RegisterPayloadHandlersEvent> { event ->
            val registrar = event.registrar("7")
            registrations.forEach { it(registrar) }
        }
    }

    fun <T : Any> registerClientbound(
        type: Class<T>, encode: (T, FriendlyByteBuf) -> Unit,
        decode: (FriendlyByteBuf) -> T, handleClient: (T) -> Unit,
    ) = bind(type, encode, decode, true) { message, _ -> handleClient(message) }

    fun <T : Any> registerOptionalClientbound(
        type: Class<T>, encode: (T, FriendlyByteBuf) -> Unit,
        decode: (FriendlyByteBuf) -> T, handleClient: (T) -> Unit,
    ) = bind(type, encode, decode, true, optional = true) { message, _ -> handleClient(message) }

    fun <T : Any> registerServerbound(
        type: Class<T>, encode: (T, FriendlyByteBuf) -> Unit,
        decode: (FriendlyByteBuf) -> T, handleServer: (T, ServerPlayer) -> Unit,
    ) = bind(type, encode, decode, false) { message, context ->
        handleServer(message, context.player() as ServerPlayer)
    }

    private fun <T : Any> bind(
        type: Class<T>, encode: (T, FriendlyByteBuf) -> Unit,
        decode: (FriendlyByteBuf) -> T, toClient: Boolean, optional: Boolean = false,
        handle: (T, IPayloadContext) -> Unit,
    ) {
        val key = CustomPacketPayload.Type<Payload<T>>(
            ResourceLocation.fromNamespaceAndPath(SvoGameIds.MOD_ID, type.simpleName.lowercase())
        )
        val codec = StreamCodec.of<RegistryFriendlyByteBuf, Payload<T>>(
            { buf, payload -> encode(payload.value, buf) }, { buf -> Payload(key, decode(buf)) }
        )
        val table = if (toClient) clientbound else serverbound
        check(table.put(type) { Payload(key, type.cast(it)) } == null)
        registrations += { registrar ->
            if (toClient) (if (optional) registrar.optional() else registrar)
                .playToClient(key, codec) { packet, ctx -> handle(packet.value, ctx) }
            else registrar.playToServer(key, codec) { packet, ctx -> handle(packet.value, ctx) }
        }
    }

    fun sendToPlayer(player: ServerPlayer, packet: Any) =
        PacketDistributor.sendToPlayer(player, clientbound.getValue(packet.javaClass)(packet))

    fun sendOptionalToPlayer(player: ServerPlayer, packet: Any): Boolean {
        val payload = clientbound.getValue(packet.javaClass)(packet)
        if (!player.connection.hasChannel(payload.type())) return false
        PacketDistributor.sendToPlayer(player, payload)
        return true
    }

    fun sendToServer(packet: Any) =
        PacketDistributor.sendToServer(serverbound.getValue(packet.javaClass)(packet))
}
