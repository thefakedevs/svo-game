package ru.lavafrai.svogame.gameMod.svoex.client.map

import net.minecraft.client.Minecraft

object ExtractionMapClient {
    fun open() {
        Minecraft.getInstance().setScreen(ExtractionMapScreen())
    }
}
