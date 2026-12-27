package ru.lavafrai.svogame.gameMod.ctf.network

import net.minecraft.network.FriendlyByteBuf

data class CtfBoundaryStatePacket(
    val active: Boolean,
    val remainingMillis: Long,
    val totalMillis: Long,
    val outsideElapsedMillis: Long,
    val forbidden: Boolean = false,
) {
    fun encode(buffer: FriendlyByteBuf) {
        // The original boolean occupied one byte. Older clients treat both active states as true.
        buffer.writeByte(if (!active) 0 else if (forbidden) 3 else 1)
        buffer.writeLong(remainingMillis)
        buffer.writeLong(totalMillis)
        buffer.writeLong(outsideElapsedMillis)
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): CtfBoundaryStatePacket {
            val flags = buffer.readUnsignedByte().toInt()
            return CtfBoundaryStatePacket(
                active = flags and 1 != 0,
                remainingMillis = buffer.readLong(),
                totalMillis = buffer.readLong(),
                outsideElapsedMillis = buffer.readLong(),
                forbidden = flags and 2 != 0,
            )
        }
    }
}
