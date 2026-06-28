package ru.lavafrai.svogame.gameMod.svoex.network

import net.minecraft.network.FriendlyByteBuf

data class SvoexSpectatorStatePacket(
    val active: Boolean,
    val status: String,
    val targetName: String?,
    val targetSquadId: String?,
    val targetSquadName: String?,
    val ownSquadId: String?,
    val ownSquadName: String?,
    val squadWiped: Boolean,
    val matchRemainingMillis: Long,
    val alivePlayers: Int,
    val totalPlayers: Int,
    val aliveSquads: Int,
    val totalSquads: Int,
) {
    fun encode(buffer: FriendlyByteBuf) {
        buffer.writeBoolean(active)
        buffer.writeUtf(status)
        buffer.writeNullableString(targetName)
        buffer.writeNullableString(targetSquadId)
        buffer.writeNullableString(targetSquadName)
        buffer.writeNullableString(ownSquadId)
        buffer.writeNullableString(ownSquadName)
        buffer.writeBoolean(squadWiped)
        buffer.writeLong(matchRemainingMillis)
        buffer.writeInt(alivePlayers)
        buffer.writeInt(totalPlayers)
        buffer.writeInt(aliveSquads)
        buffer.writeInt(totalSquads)
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): SvoexSpectatorStatePacket = SvoexSpectatorStatePacket(
            active = buffer.readBoolean(),
            status = buffer.readUtf(),
            targetName = buffer.readNullableString(),
            targetSquadId = buffer.readNullableString(),
            targetSquadName = buffer.readNullableString(),
            ownSquadId = buffer.readNullableString(),
            ownSquadName = buffer.readNullableString(),
            squadWiped = buffer.readBoolean(),
            matchRemainingMillis = buffer.readLong(),
            alivePlayers = buffer.readInt(),
            totalPlayers = buffer.readInt(),
            aliveSquads = buffer.readInt(),
            totalSquads = buffer.readInt(),
        )

        private fun FriendlyByteBuf.writeNullableString(value: String?) {
            writeBoolean(value != null)
            if (value != null) writeUtf(value)
        }

        private fun FriendlyByteBuf.readNullableString(): String? =
            if (readBoolean()) readUtf() else null
    }
}
