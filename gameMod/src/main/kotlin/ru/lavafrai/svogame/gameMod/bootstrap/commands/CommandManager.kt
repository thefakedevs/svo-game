package ru.lavafrai.svogame.gameMod.bootstrap.commands

import net.minecraftforge.event.RegisterCommandsEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import ru.lavafrai.svogame.gameMod.bootstrap.SvoGameMod
import ru.lavafrai.svogame.gameMod.common.commands.ModerateCommand
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.gameMod.bootstrap.controllers.MatchController
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.common.network.NetworkConnector
import ru.lavafrai.svogame.gameMod.common.startup.StartupConnector
import ru.lavafrai.svogame.gameMod.ctf.commands.CtfTestCommands
import ru.lavafrai.svogame.gameMod.ctf.commands.SkipPrepCommand
import ru.lavafrai.svogame.gameMod.ctf.commands.StateCommand
import ru.lavafrai.svogame.gameMod.ctf.commands.WinCommand
import ru.lavafrai.svogame.gameMod.svoex.commands.ExtractionCommand

/** Bootstrap-only command wiring; mode command implementations live in their mode packages. */
class CommandManager : KoinComponent {
    private val config by inject<ServerConfig>()
    private val controller by inject<MatchController>()
    private val network by inject<NetworkConnector>()
    private val startup by inject<StartupConnector>()

    @SubscribeEvent
    fun onRegisterCommands(event: RegisterCommandsEvent) {
        if (!config.enabled) return

        SkipPrepCommand.register(event.dispatcher, controller)
        WinCommand.register(event.dispatcher, controller)
        StateCommand.register(event.dispatcher, controller)
        CtfTestCommands(config, network, startup).register(event.dispatcher)
        ModerateCommand { SvoGameMod.isRuntimeEnabled() }.register(event.dispatcher)
        ExtractionCommand(controller, config).register(event.dispatcher)
    }
}
