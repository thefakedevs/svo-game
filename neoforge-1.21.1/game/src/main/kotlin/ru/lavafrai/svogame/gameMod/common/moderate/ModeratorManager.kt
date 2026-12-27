package ru.lavafrai.svogame.gameMod.common.moderate

import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.map.CommonMapServerState
import ru.lavafrai.svogame.gameMod.common.network.SvoGameNetwork
import java.util.UUID

/** Server thread only. The client receives only its own flag, never the positions of untracked entities. */
object ModeratorManager {
    private val moderators = mutableSetOf<UUID>()

    fun isModerating(player: ServerPlayer) = player.uuid in moderators

    fun setModerating(player: ServerPlayer, enabled: Boolean) {
        if (enabled) moderators.add(player.uuid) else moderators.remove(player.uuid)
        sync(player)
        CommonMapServerState.markersChanged()
    }

    fun sync(player: ServerPlayer) = SvoGameNetwork.sendToPlayer(player, ModerationState(isModerating(player)))

    fun onPlayerDisconnect(player: ServerPlayer) {
        moderators.remove(player.uuid)
    }

    fun clear() = moderators.clear()
}

data class ModerationState(val enabled: Boolean) {
    companion object {
        @JvmStatic
        var clientEnabled = false

        fun register() = SvoGameNetwork.registerClientbound(
            ModerationState::class.java,
            { message, buffer -> buffer.writeBoolean(message.enabled) },
            { buffer -> ModerationState(buffer.readBoolean()) },
            { packet -> clientEnabled = packet.enabled },
        )
    }
}
