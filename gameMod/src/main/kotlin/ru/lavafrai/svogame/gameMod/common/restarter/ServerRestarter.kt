package ru.lavafrai.svogame.gameMod.common.restarter

import net.minecraft.server.MinecraftServer
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig

interface ServerRestarter {
    fun requestRestart()
}