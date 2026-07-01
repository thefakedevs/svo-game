package ru.lavafrai.svogame.gameMod.common.client.map

import net.minecraft.client.Minecraft

object CommonMapClient {
    fun open() {
        Minecraft.getInstance().setScreen(CommonMapScreen())
    }
}
