package ru.lavafrai.svogame.gameMod.core

import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.commands.TestModeCommands
import ru.lavafrai.svogame.gameMod.mc.entity.FlagListener

/**
 * Unified listener registry.
 * All logic that listens to Forge events should be wired up here.
 */
object ModListeners {
    fun register() {
        MinecraftForge.EVENT_BUS.register(this)
        MinecraftForge.EVENT_BUS.register(FlagListener)
        MinecraftForge.EVENT_BUS.register(TestModeListener)
    }
}

