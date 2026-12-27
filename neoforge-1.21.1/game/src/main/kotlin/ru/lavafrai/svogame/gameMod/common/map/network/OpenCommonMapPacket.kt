package ru.lavafrai.svogame.gameMod.common.map.network

import net.minecraft.network.FriendlyByteBuf

class OpenCommonMapPacket(val fromHotkey: Boolean) {
    fun encode(buffer: FriendlyByteBuf) {
        buffer.writeBoolean(fromHotkey)
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf) = OpenCommonMapPacket(buffer.readBoolean())
    }
}
