package ru.lavafrai.svogame.gameMod.bootstrap.commands

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraftforge.event.RegisterCommandsEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import org.koin.core.context.GlobalContext
import ru.lavafrai.svogame.gameMod.bootstrap.SvoGameMod
import ru.lavafrai.svogame.gameMod.bootstrap.controllers.MatchController
import ru.lavafrai.svogame.gameMod.common.commands.ModerateCommand
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.common.config.loadConfig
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
import ru.lavafrai.svogame.gameMod.svoex.api.SvoexGameAccess
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.svoex.commands.ExtractionCommand
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame

/** Bootstrap-only command wiring; mode command implementations live in their mode packages. */
class CommandManager {
    @SubscribeEvent
    fun onRegisterCommands(event: RegisterCommandsEvent) {
        val config = loadConfig() ?: return
        if (!config.enabled) return

        SkipPrepCommand.register(event.dispatcher, ctfAccess)
        WinCommand.register(event.dispatcher, ctfAccess)
        StateCommand.register(event.dispatcher, ctfAccess)
        CtfTestCommands(config, ::networkOrNull, ::startupOrNull).register(event.dispatcher)
        ModerateCommand { SvoGameMod.isRuntimeEnabled() }.register(event.dispatcher)
        ExtractionCommand(svoexAccess, config).register(event.dispatcher)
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

    private val svoexAccess = object : SvoexGameAccess {
        override val server: MinecraftServer
            get() = currentController().server
        override val state: GameServerState
            get() = currentControllerOrNull()?.state ?: GameServerState.Idle

        override fun isStateInitialized(): Boolean = currentControllerOrNull()?.isStateInitialized() == true
        override fun isExtractionActive(): Boolean = currentControllerOrNull()?.isExtractionActive() == true
        override fun isSingleplayerDevelopment(): Boolean = currentControllerOrNull()?.isSingleplayerDevelopment() == true
        override fun startLocalExtractionEdit(player: ServerPlayer, mapId: String): Result<Unit> =
            currentControllerOrNull()?.startLocalExtractionEdit(player, mapId) ?: missingRuntime()
        override fun startLocalExtractionMatch(player: ServerPlayer, mapId: String): Result<Unit> =
            currentControllerOrNull()?.startLocalExtractionMatch(player, mapId) ?: missingRuntime()
        override fun stopLocalExtractionSession(): Result<Unit> =
            currentControllerOrNull()?.stopLocalExtractionSession() ?: missingRuntime()
        override fun giveLocalOperationMap(player: ServerPlayer): Result<Int> =
            currentControllerOrNull()?.giveLocalOperationMap(player) ?: Result.failure(runtimeUnavailable())
        override fun onRuntimeExtractionPoiPlaced(blockEntity: ExtractionPoiBlockEntity) =
            currentController().onRuntimeExtractionPoiPlaced(blockEntity)
        override fun repairExtractionPoisFromDefinition(mapId: String): Boolean =
            currentControllerOrNull()?.repairExtractionPoisFromDefinition(mapId) == true
        override fun preparePlayer(player: ServerPlayer) = currentController().preparePlayer(player)
        override fun handleExtractionPlayerJoin(player: ServerPlayer) = currentController().handleExtractionPlayerJoin(player)
        override fun handleExtractionPlayerDeath(player: ServerPlayer) = currentController().handleExtractionPlayerDeath(player)
        override fun handleExtractionPlayerLogout(player: ServerPlayer) = currentController().handleExtractionPlayerLogout(player)
        override fun handleExtractionDogTagPickup(player: ServerPlayer, stack: ItemStack): Boolean =
            currentControllerOrNull()?.handleExtractionDogTagPickup(player, stack) == true
        override fun useExtractionIntel(player: ServerPlayer, stack: ItemStack): Boolean =
            currentControllerOrNull()?.useExtractionIntel(player, stack) == true
        override fun handleExtractionPoiUse(
            player: ServerPlayer,
            blockEntity: ExtractionPoiBlockEntity,
            poiType: ExtractionPoiType,
            hand: InteractionHand,
        ): Boolean = currentControllerOrNull()?.handleExtractionPoiUse(player, blockEntity, poiType, hand) == true
        override fun teleportPlayerToSpawn(player: ServerPlayer) = currentController().teleportPlayerToSpawn(player)
        override fun shouldTeleportPlayerToSpawn(player: ServerPlayer): Boolean =
            currentControllerOrNull()?.shouldTeleportPlayerToSpawn(player) == true
        override fun shouldCancelExtractionSpectatorInteraction(player: ServerPlayer): Boolean =
            currentControllerOrNull()?.shouldCancelExtractionSpectatorInteraction(player) == true
        override fun shouldCancelExtractionSpectatorTeleport(player: ServerPlayer): Boolean =
            currentControllerOrNull()?.shouldCancelExtractionSpectatorTeleport(player) == true
        override fun switchExtractionSpectatorTarget(player: ServerPlayer, direction: Int): Boolean =
            currentControllerOrNull()?.switchExtractionSpectatorTarget(player, direction) == true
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

    private fun runtimeUnavailable() = IllegalStateException("SVO game runtime is not initialized")

    private fun missingRuntime(): Result<Unit> {
        return Result.failure(runtimeUnavailable())
    }
}
