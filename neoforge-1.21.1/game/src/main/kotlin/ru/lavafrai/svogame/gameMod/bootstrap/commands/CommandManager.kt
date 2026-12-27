package ru.lavafrai.svogame.gameMod.bootstrap.commands

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import net.neoforged.neoforge.event.RegisterCommandsEvent
import net.neoforged.bus.api.SubscribeEvent
import org.koin.core.context.GlobalContext
import ru.lavafrai.svogame.gameMod.bootstrap.SvoGameMod
import ru.lavafrai.svogame.gameMod.bootstrap.controllers.MatchController
import ru.lavafrai.svogame.gameMod.common.commands.ModerateCommand
import ru.lavafrai.svogame.gameMod.trigger.TriggerCommands
import ru.lavafrai.svogame.gameMod.common.commands.SvoMapCommand
import ru.lavafrai.svogame.gameMod.common.config.loadConfig
import ru.lavafrai.svogame.gameMod.common.config.loadModeratorIds
import ru.lavafrai.svogame.gameMod.common.network.NetworkConnector
import ru.lavafrai.svogame.gameMod.common.startup.StartupConnector
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess
import ru.lavafrai.svogame.gameMod.ctf.commands.CtfTestCommands
import ru.lavafrai.svogame.gameMod.ctf.commands.SkipPrepCommand
import ru.lavafrai.svogame.gameMod.ctf.commands.StateCommand
import ru.lavafrai.svogame.gameMod.ctf.commands.WinCommand
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.svoex.commands.SvoexCommand
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame

/** Bootstrap-only command wiring; mode command implementations live in their mode packages. */
class CommandManager {
    @SubscribeEvent
    fun onRegisterCommands(event: RegisterCommandsEvent) {
        SvoMapCommand.register(event.dispatcher)
        val config = loadConfig() ?: return
        if (!config.enabled) return

        TriggerCommands(config) { currentControllerOrNull()?.runtime }.register(event.dispatcher)
        SkipPrepCommand.register(event.dispatcher, ctfAccess)
        WinCommand.register(event.dispatcher, ctfAccess)
        StateCommand.register(event.dispatcher, ctfAccess)
        CtfTestCommands(config, ::networkOrNull, ::startupOrNull).register(event.dispatcher)
        ModerateCommand(loadModeratorIds()) { SvoGameMod.isRuntimeEnabled() }.register(event.dispatcher)
        SvoexCommand().register(event.dispatcher)
    }

    private val ctfAccess = object : CtfGameAccess {
        override val server: MinecraftServer
            get() = currentController().server
        override val state: GameServerState
            get() = currentControllerOrNull()?.state ?: GameServerState.Idle
        override val teams: TeamManager
            get() = currentController().teams

        override fun isCtfActive(): Boolean = currentControllerOrNull()?.isCtfActive() == true
        override fun preparePlayer(player: ServerPlayer) = currentController().preparePlayer(player)
        override fun beginGameOrTechnicalDefeat(game: OngoingGame) = currentController().beginGameOrTechnicalDefeat(game)
        override fun teleportPlayerToSpawn(player: ServerPlayer) = currentController().teleportPlayerToSpawn(player)
        override fun updateDefenseFlagStand(coords: Coordinates?) = currentController().updateDefenseFlagStand(coords)
        override fun onCtfFlagRaised(player: Player) = currentController().onCtfFlagRaised(player)
        override fun onCtfFlagDropped(player: Player) = currentController().onCtfFlagDropped(player)
        override fun onFlagDropped() = currentController().onFlagDropped()
        override fun onFlagPickedUp() = currentController().onFlagPickedUp()
        override fun onFlagDelivered() = currentController().onFlagDelivered()
        override fun finishGame(wonTeam: SvoTeam?) = currentController().finishGame(wonTeam)
    }

    private fun currentController(): MatchController =
        currentControllerOrNull() ?: throw IllegalStateException("SVO game runtime is not initialized")

    private fun currentControllerOrNull(): MatchController? =
        MatchRuntimeAccess.currentOrNull() as? MatchController

    private fun networkOrNull(): NetworkConnector? =
        GlobalContext.getOrNull()?.get()

    private fun startupOrNull(): StartupConnector? =
        GlobalContext.getOrNull()?.get()
}
