package ru.lavafrai.svogame.gameMod.svoex.network

import net.minecraft.network.FriendlyByteBuf

data class SvoexSpectatorCyclePacket(
    val direction: Int,
) {
    fun encode(buffer: FriendlyByteBuf) {
        buffer.writeInt(direction.coerceIn(-1, 1))
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): SvoexSpectatorCyclePacket = SvoexSpectatorCyclePacket(
            direction = buffer.readInt().coerceIn(-1, 1),
        )
    }
}
