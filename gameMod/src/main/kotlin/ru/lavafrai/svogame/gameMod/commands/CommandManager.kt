package ru.lavafrai.svogame.gameMod.commands

import net.minecraftforge.event.RegisterCommandsEvent
import net.minecraftforge.eventbus.api.SubscribeEvent

object CommandManager {
    @SubscribeEvent
    fun onRegisterCommands(event: RegisterCommandsEvent) {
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
    }
}


