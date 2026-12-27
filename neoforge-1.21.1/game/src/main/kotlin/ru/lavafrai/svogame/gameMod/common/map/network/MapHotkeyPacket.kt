package ru.lavafrai.svogame.gameMod.common.map.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.network.PacketDistributor
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.common.map.CommonMapServerState

/** Empty C2S request, empty S2C revocation. An open still requires the regular server response. */
object MapHotkeyPacket : CustomPacketPayload {
    val TYPE = CustomPacketPayload.Type<MapHotkeyPacket>(
        ResourceLocation.fromNamespaceAndPath(SvoGameIds.MOD_ID, "map_hotkey"))
    private val codec = StreamCodec.unit<RegistryFriendlyByteBuf, MapHotkeyPacket>(this)
    var closeScreen: () -> Unit = {}

    override fun type() = TYPE

    fun register(event: RegisterPayloadHandlersEvent) {
        MapHotkeyDeniedPacket.register(event)
        event.registrar("1").optional().playBidirectional(TYPE, codec) { _, context ->
            if (context.flow() == PacketFlow.SERVERBOUND) {
                CommonMapServerState.openByHotkey(context.player() as ServerPlayer)
            } else closeScreen()
        }
    }

    fun revoke(player: ServerPlayer) {
        if (player.connection.hasChannel(TYPE)) PacketDistributor.sendToPlayer(player, this)
    }
}

/** Optional R10 denial acknowledgement; the original request/open/revoke wire formats stay intact. */
object MapHotkeyDeniedPacket : CustomPacketPayload {
    val TYPE = CustomPacketPayload.Type<MapHotkeyDeniedPacket>(
        ResourceLocation.fromNamespaceAndPath(SvoGameIds.MOD_ID, "map_hotkey_denied"))
    private val codec = StreamCodec.unit<RegistryFriendlyByteBuf, MapHotkeyDeniedPacket>(this)
    var deniedScreen: () -> Unit = {}

    override fun type() = TYPE

    fun register(event: RegisterPayloadHandlersEvent) {
        event.registrar("1").optional().playToClient(TYPE, codec) { _, _ -> deniedScreen() }
    }

    fun deny(player: ServerPlayer) {
        if (player.connection.hasChannel(TYPE)) PacketDistributor.sendToPlayer(player, this)
        else MapHotkeyPacket.revoke(player) // R9 clients do not register the optional acknowledgement.
    }
}
