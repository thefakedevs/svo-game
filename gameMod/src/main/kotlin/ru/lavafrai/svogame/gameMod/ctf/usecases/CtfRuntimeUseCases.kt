package ru.lavafrai.svogame.gameMod.ctf.usecases

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.platform.ServerNotificationGateway
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagUtils
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagStandUpdatedEvent
import ru.lavafrai.svogame.gameMod.ctf.model.CtfMatchState
import ru.lavafrai.svogame.gameMod.ctf.model.GameConstants
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.ctf.model.ctfState
import ru.lavafrai.svogame.gameMod.ctf.model.withCtfState
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.platform.ServerBossBarTask
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame

/** All CTF runtime operations behind one mode-owned boundary. */
class CtfRuntimeUseCases(
    private val scope: CoroutineScope,
    private val server: MinecraftServer,
    teams: TeamManager,
    config: ServerConfig,
    logger: Logger,
    gateway: ServerNotificationGateway,
    bossBars: ServerBossBarTask,
    private val state: () -> GameServerState,
    private val transition: (GameServerState) -> Unit,
    private val finish: (SvoTeam?) -> Unit,
    private val keepAttackNearSpawn: (OngoingGame) -> Unit,
    private val postFlagStandUpdated: (FlagStandUpdatedEvent) -> Unit,
) {
    private val notification = CtfNotificationUseCase(gateway, teams)
    private val boundary = CtfBoundaryUseCase(server, teams, config, logger)
    private val flagStand = CtfFlagStandUseCase(server, logger, state, transition, postFlagStandUpdated)
    private val overtime = CtfOvertimeUseCase(scope, logger, state, transition, finish)
    private val bossBar = CtfBossBarUseCase(bossBars, notification, state)
    private val phase = CtfPhaseUseCase(scope, logger, notification, state, transition, finish, keepAttackNearSpawn, ::isFlagCarriedByAttack, ::startOvertime, bossBar::preparation, bossBar::game)

    fun schedule(current: GameServerState.InGame) = phase.schedule(current)
    fun cancel() = phase.cancel()
    fun begin(game: OngoingGame) = phase.beginGameOrTechnicalDefeat(game)
    fun tickBoundary(current: GameServerState.InGame) = boundary.tick(current)
    fun hasBoundaryWarnings() = boundary.hasWarnings()
    fun clearBoundary() = boundary.clear()
    fun updateFlagStand(coords: Coordinates?) = flagStand.updateDefenseFlagStand(coords)
    fun spawnFlag() = flagStand.spawnFlagAtDefenseStandIfAvailable()
    fun onFlagDropped() = overtime.onFlagDropped()
    fun onFlagPickedUp() = overtime.onFlagPickedUp()
    fun onFlagDelivered() = overtime.onFlagDelivered()
    fun onFlagRaised(player: net.minecraft.world.entity.player.Player) = notification.flagRaised(player)
    fun onFlagDroppedBy(player: net.minecraft.world.entity.player.Player) = notification.flagDropped(player)
    fun announceOutcome(team: SvoTeam?) = notification.announceOutcome(team)

    private fun startOvertime(game: OngoingGame) {
        val current = state() as? GameServerState.InGame ?: return
        val ctf = current.ctfState ?: return
        transition(current.withCtfState(ctf.copy(phase = GamePhase.Overtime, overtimeStartTime = Clock.System.now(), flagDroppedTime = null)))
        scope.launch { bossBar.overtime(game) }
    }

    private fun isFlagCarriedByAttack(): Boolean = (state() as? GameServerState.InGame)?.game?.attackTeam
        ?.mapNotNull { server.playerList.getPlayer(it.uuid) }
        ?.any(FlagUtils::isCarryingFlag) == true
}
