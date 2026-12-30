package ru.lavafrai.svogame.gameMod.trigger

import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.network.PacketDistributor
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import ru.lavafrai.svogame.gameMod.common.SvoGameIds
import ru.lavafrai.svogame.gameMod.common.network.SvoGameNetwork
import ru.lavafrai.svogame.shared.models.match.TriggerSides
import java.util.UUID

/** Team totals plus the recipient's own side and eligibility. Empty rows dismiss a finished match. */
data class TriggerHudPacket(
    val id: UUID, val tick: Int, val limit: Int, val rows: List<Row>,
    val own: String? = null, val zone: TriggerZone = TriggerZone.OUTSIDE,
    val shift: TriggerShift? = null,
) : CustomPacketPayload {
    data class Row(val side: String, val players: Int, val score: Int)

    override fun type() = TIMED

    fun send(player: ServerPlayer) {
        // Exactly one snapshot per update. Older peers keep the original protocol-7 payload.
        if (shift != null && player.connection.hasChannel(TIMED)) PacketDistributor.sendToPlayer(player, this)
        else SvoGameNetwork.sendToPlayer(player, this)
    }

    fun encode(buf: FriendlyByteBuf) {
        encodeBase(buf)
        buf.writeNullable(shift) { out, clock ->
            out.writeBoolean(clock.moving)
            out.writeVarInt(clock.seconds)
        }
    }

    private fun encodeBase(buf: FriendlyByteBuf) {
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

        private val TIMED = CustomPacketPayload.Type<TriggerHudPacket>(
            ResourceLocation.fromNamespaceAndPath(SvoGameIds.MOD_ID, "trigger_hud_timed"))
        private val codec = StreamCodec.of<RegistryFriendlyByteBuf, TriggerHudPacket>(
            { buf, packet -> packet.encode(buf) }, ::decode)

        fun register(modBus: IEventBus) {
            SvoGameNetwork.registerClientbound(
                TriggerHudPacket::class.java, TriggerHudPacket::encodeBase, ::decodeBase, { client?.invoke(it) }
            )
            modBus.addListener<RegisterPayloadHandlersEvent> { event ->
                event.registrar("1").optional().playToClient(TIMED, codec) { packet, _ -> client?.invoke(packet) }
            }
        }

        fun decode(buf: FriendlyByteBuf): TriggerHudPacket = decodeBase(buf).copy(
            shift = buf.readNullable { TriggerShift(it.readBoolean(), it.readVarInt()) })

        private fun decodeBase(buf: FriendlyByteBuf): TriggerHudPacket {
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
