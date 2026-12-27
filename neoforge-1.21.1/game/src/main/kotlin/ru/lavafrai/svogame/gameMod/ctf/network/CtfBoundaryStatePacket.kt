package ru.lavafrai.svogame.gameMod.ctf.network

import net.minecraft.network.FriendlyByteBuf

data class CtfBoundaryStatePacket(
    val active: Boolean,
    val remainingMillis: Long,
    val totalMillis: Long,
    val outsideElapsedMillis: Long,
    val forbidden: Boolean = false,
    val preparation: Boolean = false,
) {
    fun encode(buffer: FriendlyByteBuf) {
        // Preserve the single flags byte and the old active/forbidden bits.
        buffer.writeByte(when {
            !active -> 0
            forbidden -> 3
            preparation -> 5
            else -> 1
        })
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
                preparation = flags and 4 != 0,
            )
        }
    }
}
