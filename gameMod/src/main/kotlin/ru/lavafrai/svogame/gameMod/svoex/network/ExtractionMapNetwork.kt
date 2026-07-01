package ru.lavafrai.svogame.gameMod.svoex.network

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.network.SvoGameNetwork

object ExtractionMapNetwork {
    private var registered = false
    private var clientHandler: (() -> Unit)? = null
    private var pendingOpen = false

    @Synchronized
    fun register() {
        if (registered) return
        SvoGameNetwork.registerClientbound(
            type = OpenExtractionMapPacket::class.java,
            encode = { message, buffer -> message.encode(buffer) },
            decode = OpenExtractionMapPacket::decode,
            handleClient = {
                val handler = clientHandler
                if (handler == null) {
                    pendingOpen = true
                } else {
                    handler()
                }
            },
        )
        registered = true
    }

    fun registerClientHandler(handler: () -> Unit) {
        clientHandler = handler
        if (pendingOpen) {
            pendingOpen = false
            handler()
        }
    }

    fun sendOpenToPlayer(player: ServerPlayer) {
        SvoGameNetwork.sendToPlayer(player, OpenExtractionMapPacket())
    }
}
