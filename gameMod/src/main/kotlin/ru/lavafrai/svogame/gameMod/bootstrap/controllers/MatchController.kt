package ru.lavafrai.svogame.gameMod.bootstrap.controllers

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import org.koin.core.context.startKoin
import ru.lavafrai.svogame.gameMod.bootstrap.di.gameModule
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.bootstrap.runtime.EventServerRuntime
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess
import ru.lavafrai.svogame.gameMod.svoex.api.SvoexGameAccess
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeView
import ru.lavafrai.svogame.gameMod.svoex.runtime.SvoexSpectatorPacketAccess
import ru.lavafrai.svogame.gameMod.svoex.runtime.SvoexSpectatorPacketGuard
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.EditStopRequest
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest

/**
 * Thin entry point for Forge listeners, commands and the public game API.
 *
 * It intentionally contains no match actions: all stateful work is delegated to
 * mode-owned use cases. Keeping this controller narrow lets future modes add
 * their own use cases without leaking implementation details through event adapters.
 */
class MatchController(
    override val server: MinecraftServer,
) : MatchRuntimeView, SvoexSpectatorPacketGuard, CtfGameAccess, SvoexGameAccess {
    private val runtime: EventServerRuntime

    override val state: GameServerState
        get() = runtime.state

    override val teams: TeamManager
        get() = runtime.teams

    val notification
        get() = runtime.notification

    init {
        startKoin {
            modules(gameModule(this@MatchController, server))
        }
        runtime = EventServerRuntime(server, this)
        MatchRuntimeAccess.install(this)
        SvoexSpectatorPacketAccess.install(this)
    }

    fun closeRuntimeAccess() {
        MatchRuntimeAccess.clear(this)
        SvoexSpectatorPacketAccess.clear(this)
    }

    override fun isStateInitialized() = runtime.isStateInitialized()
    override fun isCtfActive() = runtime.isCtfActive()
    override fun isExtractionActive() = runtime.isExtractionActive()
    override fun isSingleplayerDevelopment() = runtime.isSingleplayerDevelopment()

    override fun startLocalExtractionEdit(player: ServerPlayer, mapId: String) =
        runtime.startLocalExtractionEdit(player, mapId)

    override fun startLocalExtractionMatch(player: ServerPlayer, mapId: String) =
        runtime.startLocalExtractionMatch(player, mapId)

    override fun stopLocalExtractionSession() = runtime.stopLocalExtractionSession()
    override fun giveLocalOperationMap(player: ServerPlayer) = runtime.giveLocalOperationMap(player)
    override fun onRuntimeExtractionPoiPlaced(blockEntity: ExtractionPoiBlockEntity) =
        runtime.onRuntimeExtractionPoiPlaced(blockEntity)

    fun onServerStarting() = runtime.onServerStarting()
    fun onWipeRequest(request: PregameWipeRequest) = runtime.onWipeRequest(request)
    fun onEditStop(request: EditStopRequest) = runtime.onEditStop(request)
    fun onPrepareGame(request: PrepareGameRequest) = runtime.onPrepareGame(request)
    fun onAddPlayer(request: AddPlayerRequest) = runtime.onAddPlayer(request)
    override fun beginGameOrTechnicalDefeat(game: OngoingGame) = runtime.beginGameOrTechnicalDefeat(game)

    override fun repairExtractionPoisFromDefinition(mapId: String) =
        runtime.repairExtractionPoisFromDefinition(mapId)

    override fun preparePlayer(player: ServerPlayer) = runtime.preparePlayer(player)
    override fun handleExtractionPlayerJoin(player: ServerPlayer) = runtime.handleExtractionPlayerJoin(player)
    override fun handleExtractionPlayerDeath(player: ServerPlayer) = runtime.handleExtractionPlayerDeath(player)
    override fun handleExtractionPlayerLogout(player: ServerPlayer) = runtime.handleExtractionPlayerLogout(player)
    override fun handleExtractionDogTagPickup(player: ServerPlayer, stack: ItemStack) =
        runtime.handleExtractionDogTagPickup(player, stack)

    override fun useExtractionIntel(player: ServerPlayer, stack: ItemStack) = runtime.useExtractionIntel(player, stack)
    override fun handleExtractionPoiUse(
        player: ServerPlayer,
        blockEntity: ExtractionPoiBlockEntity,
        poiType: ExtractionPoiType,
        hand: InteractionHand,
    ) = runtime.handleExtractionPoiUse(player, blockEntity, poiType, hand)

    override fun teleportPlayerToSpawn(player: ServerPlayer) = runtime.teleportPlayerToSpawn(player)
    override fun shouldTeleportPlayerToSpawn(player: ServerPlayer) = runtime.shouldTeleportPlayerToSpawn(player)
    override fun shouldCancelExtractionSpectatorInteraction(player: ServerPlayer) =
        runtime.shouldCancelExtractionSpectatorInteraction(player)

    override fun shouldCancelExtractionSpectatorTeleport(player: ServerPlayer) =
        runtime.shouldCancelExtractionSpectatorTeleport(player)

    override fun switchExtractionSpectatorTarget(player: ServerPlayer, direction: Int) =
        runtime.switchExtractionSpectatorTarget(player, direction)

    override fun updateDefenseFlagStand(coords: Coordinates?) = runtime.updateDefenseFlagStand(coords)
    override fun onCtfFlagRaised(player: Player) = runtime.onCtfFlagRaised(player)
    override fun onCtfFlagDropped(player: Player) = runtime.onCtfFlagDropped(player)
    override fun onFlagDropped() = runtime.onFlagDropped()
    override fun onFlagPickedUp() = runtime.onFlagPickedUp()
    override fun onFlagDelivered() = runtime.onFlagDelivered()
    override fun finishGame(wonTeam: SvoTeam?) = runtime.finishGame(wonTeam)
    override fun getOngoingGameOrNull() = runtime.getOngoingGameOrNull()
}
