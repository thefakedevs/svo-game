package ru.lavafrai.svogame.gameMod.ctf.network

import net.minecraft.network.FriendlyByteBuf

data class CtfBoundaryStatePacket(
    val active: Boolean,
    val remainingMillis: Long,
    val totalMillis: Long,
    val outsideElapsedMillis: Long,
) {
    fun encode(buffer: FriendlyByteBuf) {
        buffer.writeBoolean(active)
        buffer.writeLong(remainingMillis)
        buffer.writeLong(totalMillis)
        buffer.writeLong(outsideElapsedMillis)
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): CtfBoundaryStatePacket = CtfBoundaryStatePacket(
            active = buffer.readBoolean(),
            remainingMillis = buffer.readLong(),
            totalMillis = buffer.readLong(),
            outsideElapsedMillis = buffer.readLong(),
        )
    }
}
