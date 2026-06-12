package ru.lavafrai.svogame.gameMod.commands

import net.minecraftforge.event.RegisterCommandsEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.loading.FMLEnvironment
import ru.lavafrai.svogame.gameMod.config.loadConfig

object CommandManager {
    @SubscribeEvent
    fun onRegisterCommands(event: RegisterCommandsEvent) {
        val config = loadConfig() ?: return
        if (!config.enabled) return
        if (config.autoDisableInSingleplayer && !FMLEnvironment.dist.isDedicatedServer) return

        // Registering Skip Prep Command
        SkipPrepCommand.register(event.dispatcher)

        // Registering Win Command
        WinCommand.register(event.dispatcher)

        // Registering State Command
        StateCommand.register(event.dispatcher)

        // Registering Test Mode Commands
        TestModeCommands.registerCommands(event.dispatcher)

        // Registering Moderate Command
        ModerateCommand.register(event.dispatcher)

        // Registering Extraction Command
        ExtractionCommand.register(event.dispatcher)
    }
}


