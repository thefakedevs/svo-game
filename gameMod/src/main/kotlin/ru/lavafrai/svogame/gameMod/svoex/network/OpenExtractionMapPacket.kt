package ru.lavafrai.svogame.gameMod.svoex.network

import net.minecraft.network.FriendlyByteBuf

class OpenExtractionMapPacket {
    fun encode(buffer: FriendlyByteBuf) {
    }

    companion object {
        fun decode(buffer: FriendlyByteBuf): OpenExtractionMapPacket = OpenExtractionMapPacket()
    }
}
