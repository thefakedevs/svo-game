package ru.lavafrai.svogame.gameMod.bootstrap.controllers

import net.minecraft.world.scores.ScoreHolder
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import org.koin.core.context.startKoin
import ru.lavafrai.svogame.gameMod.bootstrap.di.gameModule
import ru.lavafrai.svogame.gameMod.bootstrap.runtime.EventServerRuntime
import ru.lavafrai.svogame.gameMod.ctf.api.CtfGameAccess
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeView
import ru.lavafrai.svogame.gameMod.svoex.usecases.ExtractionPhaseSkipResult
import ru.lavafrai.svogame.gameMod.svoex.usecases.ExtractionPhaseSnapshot
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.EditStopRequest
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest

/**
 * Thin entry point for NeoForge listeners, commands and the public game API.
 */
class MatchController(
    override val server: MinecraftServer,
) : MatchRuntimeView, CtfGameAccess {
    internal val runtime: EventServerRuntime

    override val state: GameServerState
        get() = runtime.state

    override val teams: TeamManager
        get() = runtime.teams

    override val voiceSquads get() = runtime.voiceSquads

    val notification
        get() = runtime.notification

    init {
        startKoin {
            modules(gameModule(this@MatchController, server))
        }
        runtime = EventServerRuntime(server, this)
        MatchRuntimeAccess.install(this)
    }

    fun closeRuntimeAccess() {
        MatchRuntimeAccess.clear(this)
    }

    override fun isStateInitialized() = runtime.isStateInitialized()
    override fun isCtfActive() = runtime.isCtfActive()
    fun onServerStarting() = runtime.onServerStarting()
    fun onWipeRequest(request: PregameWipeRequest) = runtime.onWipeRequest(request)
    fun onEditStop(request: EditStopRequest) = runtime.onEditStop(request)
    fun onPrepareGame(request: PrepareGameRequest) = runtime.onPrepareGame(request)
    fun onAddPlayer(request: AddPlayerRequest) = runtime.onAddPlayer(request)
    override fun beginGameOrTechnicalDefeat(game: OngoingGame) = runtime.beginGameOrTechnicalDefeat(game)

    fun getExtractionPhaseSnapshot(): ExtractionPhaseSnapshot? = runtime.getExtractionPhaseSnapshot()
    fun skipExtractionPhase(): ExtractionPhaseSkipResult? = runtime.skipExtractionPhase()

    override fun preparePlayer(player: ServerPlayer) = runtime.preparePlayer(player)
    override fun teleportPlayerToSpawn(player: ServerPlayer) = runtime.teleportPlayerToSpawn(player)
    override fun updateDefenseFlagStand(coords: Coordinates?) = runtime.updateDefenseFlagStand(coords)
    override fun onCtfFlagRaised(player: Player) = runtime.onCtfFlagRaised(player)
    override fun onCtfFlagDropped(player: Player) = runtime.onCtfFlagDropped(player)
    override fun onFlagDropped() = runtime.onFlagDropped()
    override fun onFlagPickedUp() = runtime.onFlagPickedUp()
    override fun onFlagDelivered() = runtime.onFlagDelivered()
    override fun finishGame(wonTeam: SvoTeam?) = runtime.finishGame(wonTeam)
    override fun getOngoingGameOrNull() = runtime.getOngoingGameOrNull()
    override fun onTeamJoin(server: MinecraftServer, team: String, targets: Collection<ScoreHolder>) {
        if (server === this.server) runtime.onTeamJoin(team, targets)
    }
}
