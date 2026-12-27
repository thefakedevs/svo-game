package ru.lavafrai.svogame.gameMod.trigger

import net.minecraft.network.FriendlyByteBuf
import ru.lavafrai.svogame.gameMod.common.network.SvoGameNetwork
import ru.lavafrai.svogame.shared.models.match.TriggerSides
import java.util.UUID

/** Team totals plus the recipient's own side and eligibility. Empty rows dismiss a finished match. */
data class TriggerHudPacket(
    val id: UUID, val tick: Int, val limit: Int, val rows: List<Row>,
    val own: String? = null, val zone: TriggerZone = TriggerZone.OUTSIDE,
) {
    data class Row(val side: String, val players: Int, val score: Int)

    fun encode(buf: FriendlyByteBuf) {
        buf.writeUUID(id)
        buf.writeVarInt(tick)
        buf.writeVarInt(limit)
        buf.writeVarInt(rows.size)
        for (row in rows) {
            buf.writeUtf(row.side, 8)
            buf.writeVarInt(row.players)
            buf.writeVarInt(row.score)
        }
        // Zero is a spectator. A row index never exposes another player's identity or position.
        buf.writeVarInt(rows.indexOfFirst { it.side == own } + 1)
        buf.writeEnum(zone)
    }

    companion object {
        const val PREPARATION_KEY = "svocraft.trigger.timer.preparation"
        const val BATTLE_KEY = "svocraft.trigger.timer.battle"
        var client: ((TriggerHudPacket) -> Unit)? = null

        fun register() = SvoGameNetwork.registerClientbound(
            TriggerHudPacket::class.java, TriggerHudPacket::encode, ::decode, { client?.invoke(it) }
        )

        fun decode(buf: FriendlyByteBuf): TriggerHudPacket {
            val id = buf.readUUID()
            val tick = buf.readVarInt()
            val limit = buf.readVarInt()
            val count = buf.readVarInt()
            require(tick >= 0 && limit in 1..1_000_000 && (count == 0 || count in 2..3))
            val rows = List(count) {
                val row = Row(buf.readUtf(8), buf.readVarInt(), buf.readVarInt())
                require(row.side in TriggerSides.names && row.players >= 0 && row.score in 0..limit)
                row
            }
            require(rows.distinctBy { it.side }.size == count)
            val slot = buf.readVarInt()
            require(slot in 0..rows.size)
            val zone = buf.readEnum(TriggerZone::class.java)
            require(slot != 0 || zone == TriggerZone.OUTSIDE)
            return TriggerHudPacket(id, tick, limit, rows, rows.getOrNull(slot - 1)?.side, zone)
        }
    }
}
