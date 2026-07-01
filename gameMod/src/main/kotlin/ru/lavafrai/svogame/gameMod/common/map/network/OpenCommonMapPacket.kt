package ru.lavafrai.svogame.gameMod.common.map.network

import net.minecraft.network.FriendlyByteBuf

class OpenCommonMapPacket {
    fun encode(buffer: FriendlyByteBuf) {
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): OpenCommonMapPacket = OpenCommonMapPacket()
    }
}
