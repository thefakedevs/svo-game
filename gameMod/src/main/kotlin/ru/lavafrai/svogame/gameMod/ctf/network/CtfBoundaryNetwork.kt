package ru.lavafrai.svogame.gameMod.ctf.network

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.network.SvoGameNetwork

/** CTF-owned registration and delivery facade for the boundary HUD packet. */
object CtfBoundaryNetwork {
    private var registered = false
    private var clientHandler: ((CtfBoundaryStatePacket) -> Unit)? = null

    @Synchronized
    fun register() {
        if (registered) return
        SvoGameNetwork.registerClientbound(
            type = CtfBoundaryStatePacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = CtfBoundaryStatePacket::decode,
            handleClient = { packet -> clientHandler?.invoke(packet) },
        )
        registered = true
    }

    fun registerClientHandler(handler: (CtfBoundaryStatePacket) -> Unit) {
        clientHandler = handler
    }

    fun sendToPlayer(player: ServerPlayer, packet: CtfBoundaryStatePacket) {
        SvoGameNetwork.sendToPlayer(player, packet)
    }
}
