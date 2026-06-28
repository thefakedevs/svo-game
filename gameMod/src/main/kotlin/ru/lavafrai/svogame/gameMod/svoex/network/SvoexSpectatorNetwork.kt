package ru.lavafrai.svogame.gameMod.svoex.network

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.network.SvoGameNetwork
import ru.lavafrai.svogame.gameMod.svoex.spectator.SvoexSpectatorBridge

object SvoexSpectatorNetwork {
    private var registered = false
    private var clientHandler: ((SvoexSpectatorStatePacket) -> Unit)? = null
    private var pendingClientPacket: SvoexSpectatorStatePacket? = null

    @Synchronized
    fun register() {
        if (registered) return
        SvoGameNetwork.registerClientbound(
            type = SvoexSpectatorStatePacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = SvoexSpectatorStatePacket::decode,
            handleClient = { packet ->
                val handler = clientHandler
                if (handler == null) {
                    pendingClientPacket = packet
                } else {
                    handler(packet)
                }
            },
        )
        SvoGameNetwork.registerServerbound(
            type = SvoexSpectatorCyclePacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = SvoexSpectatorCyclePacket::decode,
            handleServer = { packet, player -> SvoexSpectatorBridge.cycleCamera(player, packet.direction) },
        )
        registered = true
    }

    fun registerClientHandler(handler: (SvoexSpectatorStatePacket) -> Unit) {
        clientHandler = handler
        pendingClientPacket?.let(handler)
        pendingClientPacket = null
    }

    fun sendToPlayer(player: ServerPlayer, packet: SvoexSpectatorStatePacket) {
        SvoGameNetwork.sendToPlayer(player, packet)
    }

    fun sendCycle(direction: Int) {
        SvoGameNetwork.sendToServer(SvoexSpectatorCyclePacket(direction.coerceIn(-1, 1)))
    }
}
