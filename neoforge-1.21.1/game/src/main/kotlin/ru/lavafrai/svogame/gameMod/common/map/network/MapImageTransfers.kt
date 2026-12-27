package ru.lavafrai.svogame.gameMod.common.map.network

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.map.CommonMapServerState
import ru.lavafrai.svogame.gameMod.common.network.SvoGameNetwork
import java.util.UUID

/**
 * Server-thread queue. The immutable PNG is shared by all viewers. A slow or
 * very large transfer yields its place to other players after every batch.
 */
internal object MapImageTransfers {
    private const val PIECES_PER_PLAYER = 4
    private const val PIECES_PER_TICK = 16
    private class Transfer(val mapId: String, val hash: String, val bytes: ByteArray, var offset: Int = 0)
    private val pending = linkedMapOf<UUID, Transfer>()

    fun enqueue(player: ServerPlayer, id: String, hash: String, bytes: ByteArray) {
        require(bytes.isNotEmpty())
        pending[player.uuid] = Transfer(id, hash, bytes)
    }

    fun cancel(player: ServerPlayer) { pending.remove(player.uuid) }
    fun clear() { pending.clear() }

    fun tick(server: MinecraftServer) {
        var budget = PIECES_PER_TICK
        repeat(pending.size) {
            if (budget <= 0) return
            val key = pending.keys.first()
            val entry = pending.remove(key) ?: return@repeat
            val player = server.playerList.getPlayer(key) ?: return@repeat
            if (!CommonMapServerState.canUseMap(player, entry.mapId)) return@repeat
            if (entry.offset == 0) {
                SvoGameNetwork.sendToPlayer(player, MapImageBeginS2CPacket(entry.mapId, entry.hash, entry.bytes.size))
            }
            var count = minOf(budget, PIECES_PER_PLAYER)
            while (count-- > 0 && entry.offset < entry.bytes.size) {
                val end = minOf(entry.offset + MAP_IMAGE_CHUNK_SIZE, entry.bytes.size)
                SvoGameNetwork.sendToPlayer(player, MapImageChunkS2CPacket(
                    entry.mapId, entry.hash, entry.offset, entry.bytes.copyOfRange(entry.offset, end)
                ))
                entry.offset = end
                budget--
            }
            if (entry.offset == entry.bytes.size) {
                SvoGameNetwork.sendToPlayer(player, MapImageEndS2CPacket(entry.mapId, entry.hash))
            } else {
                pending[key] = entry
            }
        }
    }
}
