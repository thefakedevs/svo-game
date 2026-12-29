package ru.lavafrai.svogame.gameMod.ctf.usecases

import kotlinx.coroutines.CoroutineScope
import ru.lavafrai.svogame.gameMod.common.config.FlagStandSupply
import ru.lavafrai.svogame.gameMod.ctf.content.CtfContent
import ru.lavafrai.svogame.gameMod.ctf.model.withCtfState
import ru.lavafrai.svogame.gameMod.shared.modes.ctfRules
import ru.lavafrai.svogame.shared.models.match.isPublic
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import kotlinx.datetime.Instant
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagStandUpdatedEvent
import ru.lavafrai.svogame.gameMod.ctf.model.ctfState
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.platform.ServerBossBarTask
import ru.lavafrai.svogame.gameMod.shared.platform.ServerNotificationGateway
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest

/**
 * Mode boundary for all CTF orchestration.
 *
 * Bootstrap supplies lifecycle callbacks; preparation, player handling, CTF world
 * setup and runtime side effects stay inside the CTF package.
 */
class CtfMatchRuntimeCoordinator(
    scope: CoroutineScope,
    private val server: MinecraftServer,
    teams: TeamManager,
    logger: Logger,
    notification: ServerNotificationGateway,
    bossBars: ServerBossBarTask,
    private val state: () -> GameServerState,
    private val transition: (GameServerState) -> Unit,
    finish: (SvoTeam?) -> Unit,
    postFlagStandUpdated: (FlagStandUpdatedEvent) -> Unit,
) {
    private val preparation = CtfMatchPreparationUseCase()
    private val spawn = CtfSpawnUseCase(server, teams, logger)
    private val roster = CtfPlayerRosterUseCase(
        server = server,
        teams = teams,
        logger = logger,
        spawn = spawn,
        transition = transition,
    )
    private val runtime = CtfRuntimeUseCases(
        scope = scope,
        server = server,
        teams = teams,
        logger = logger,
        gateway = notification,
        bossBars = bossBars,
        state = state,
        transition = transition,
        finish = finish,
        keepAttackNearSpawn = spawn::teleportAttackPlayersIfTooFar,
        postFlagStandUpdated = postFlagStandUpdated,
    )

    fun prepare(request: PrepareGameRequest, now: Instant, mapInfo: MapInfoResult.Success): PreparedCtfMatch =
        preparation.prepare(request, now, mapInfo)

    /** Public matches can run without an operator issuing /give. Persist one recipient per game. */
    fun supplyFlagStand(current: GameServerState.InGame) {
        val game = current.game
        if (server.tickCount % game.ctfRules.checkIntervalTicks != 0) return
        val data = current.ctfState ?: return
        if (data.phase != GamePhase.Preparation || data.flagStandIssuedTo != null || data.defenseFlagStand != null) return
        when (game.ctfRules.flagStandSupply) {
            FlagStandSupply.MANUAL -> return
            FlagStandSupply.PUBLIC -> if (game.matchBootSpec?.isPublic() != true) return
            FlagStandSupply.ALWAYS -> Unit
        }
        for (defender in game.defenseTeam) {
            val player = server.playerList.getPlayer(defender.uuid) ?: continue
            if (!player.isAlive || player.isSpectator) continue
            val item = ItemStack(CtfContent.FLAG_STAND_ITEM.get())
            if (!player.inventory.contains(item) && !player.inventory.add(item)) continue
            transition(current.withCtfState(data.copy(flagStandIssuedTo = defender.uuid.toString())))
            player.sendSystemMessage(Component.literal("До конца подготовки поставьте флаг в зоне, доступной обеим командам."))
            return
        }
    }

    fun prepareWorld(game: OngoingGame) = roster.prepareWorld(game)

    fun addPlayer(current: GameServerState.InGame, request: AddPlayerRequest): Result<Unit> =
        roster.addPlayer(current, request)

    fun prepareExistingPlayer(player: ServerPlayer, game: OngoingGame) =
        roster.prepareExistingPlayer(player, game)

    internal fun respawnTarget(player: ServerPlayer, game: OngoingGame) = spawn.target(player, game)

    fun teleportPlayerToSpawn(player: ServerPlayer, game: OngoingGame) =
        spawn.teleportPlayerToSpawn(player, game)

    fun begin(game: OngoingGame) = runtime.begin(game)
    fun schedule(current: GameServerState.InGame) = runtime.schedule(current)
    fun cancel() = runtime.cancel()

    fun spawnFlagWhenGamePhase() {
        val current = state() as? GameServerState.InGame ?: return
        if (current.ctfState?.phase == GamePhase.Game) runtime.spawnFlag()
    }

    fun updateFlagStand(coords: Coordinates?) = runtime.updateFlagStand(coords)
    fun onFlagRaised(player: Player) = runtime.onFlagRaised(player)
    fun onFlagDroppedBy(player: Player) = runtime.onFlagDroppedBy(player)
    fun onFlagDropped() = runtime.onFlagDropped()
    fun onFlagPickedUp() = runtime.onFlagPickedUp()
    fun onFlagDelivered() = runtime.onFlagDelivered()
    fun announceOutcome(team: SvoTeam?) = runtime.announceOutcome(team)
}
