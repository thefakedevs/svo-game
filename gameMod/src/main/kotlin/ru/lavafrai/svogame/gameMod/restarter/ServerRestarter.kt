package ru.lavafrai.svogame.gameMod.restarter

import net.minecraft.server.MinecraftServer
import ru.lavafrai.svogame.gameMod.config.ServerConfig

interface ServerRestarter {
    fun requestRestart()
}