package ru.lavafrai.svogame.gameMod.svoex.runtime

import kotlinx.coroutines.CoroutineScope
import net.minecraft.server.MinecraftServer
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.common.startup.StartupConnector
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.platform.ServerNotificationGateway
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.gameMod.svoex.model.withExtractionState
import ru.lavafrai.svogame.gameMod.svoex.usecases.*
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest

/**
 * Mode-owned object graph for an SVOEX server runtime.
 *
 * Bootstrap supplies lifecycle callbacks only. This class owns construction and
 * wiring of SVOEX use cases, including their internal dependency cycles.
 */
class SvoexRuntimeComponents(
    scope: CoroutineScope,
    server: MinecraftServer,
    config: ServerConfig,
    logger: Logger,
    teams: TeamManager,
    notification: ServerNotificationGateway,
    startup: StartupConnector,
    private val state: () -> GameServerState,
    private val transition: (GameServerState) -> Unit,
    prepareGame: (PrepareGameRequest) -> Unit,
    finishGame: (SvoTeam?) -> Unit,
    isSingleplayerDevelopment: () -> Boolean,
) {
    private fun updateExtraction(transform: (ExtractionMatchState) -> ExtractionMatchState) {
        val current = state() as? GameServerState.InGame ?: return
        val extraction = current.extractionState ?: return
        transition(current.withExtractionState(transform(extraction)))
    }

    private val phaseScheduler by lazy {
        ExtractionPhaseScheduler(scope, state) { current -> phase.complete(current) }
    }

    val phaseScheduling by lazy {
        SvoexPhaseSchedulingUseCase(
            scheduler = phaseScheduler,
            logger = logger,
            transition = phase::transition,
            complete = phase::complete,
        )
    }

    private val squads = SvoexSquads(server, teams)

    val operationMaps by lazy {
        SvoexOperationMapUseCase(
            server = server,
            logger = logger,
            operationMapItem = { SvoexContent.OPERATION_MAP.get() },
            squads = squads,
            updateExtractionState = ::updateExtraction,
        )
    }

    private val kits by lazy {
        SvoexKitUseCase(config, logger, operationMaps, squads, ::updateExtraction)
    }

    val world by lazy {
        SvoexWorldUseCase(server, logger, teams, operationMaps, state, ::updateExtraction)
    }

    val development by lazy {
        SvoexDevelopmentUseCase(
            isSingleplayerDevelopment = isSingleplayerDevelopment,
            currentState = state,
            operationMaps = operationMaps,
            kits = kits,
            squadIdForPlayer = { player ->
                (state() as? GameServerState.InGame)?.extractionState?.let { extraction -> squads.squadIdOf(player, extraction) }
            },
        )
    }

    val localSessions by lazy {
        SvoexLocalSessionUseCase(
            config = config,
            logger = logger,
            startup = startup,
            stateProvider = state,
            turnState = transition,
            prepareGame = prepareGame,
            isExtractionActive = { (state() as? GameServerState.InGame)?.extractionState != null },
            preparePlayer = playerRuntime::prepare,
            teleportPlayerToSpawn = { player -> currentGame()?.let { playerRuntime.teleportToSpawn(player) } },
        )
    }

    val matchPreparation by lazy { SvoexMatchPreparationUseCase(server, logger, config) }
    val matchStart by lazy { SvoexMatchStartUseCase(matchPreparation) }
    val stateHydration by lazy { SvoexStateHydrationUseCase(logger) }

    private val evacuationUi = SvoexEvacuationUiUseCase(server)
    private val channelPresentation = SvoexChannelPresentationUseCase()
    private val spectator = SvoexSpectatorUseCase(server, logger, squads)
    private val squadNotifier = SvoexSquadNotifierUseCase(server, logger, squads)
    private val spawn = SvoexSpawnUseCase(server, logger, squads)

    private val dogTags: SvoexDogTagItemUseCase by lazy {
        SvoexDogTagItemUseCase(
            dogTagItem = { SvoexContent.DOG_TAG.get() },
            currentMatchId = { (state() as? GameServerState.InGame)?.game?.gameId?.toString() },
        )
    }

    private val deathCards: SvoexDeathCardUseCase by lazy {
        SvoexDeathCardUseCase(server, logger, dogTags, squads)
    }

    private val channels: SvoexChannelUseCase by lazy {
        SvoexChannelUseCase(
            server, config, logger, channelPresentation, deathCards, squadNotifier, squads, state, ::updateExtraction,
            prepareRevivedPlayer = { player, extraction ->
                playerRuntime.prepare(player)
                val currentExtraction = (state() as? GameServerState.InGame)?.extractionState ?: extraction
                kits.giveReviveKit(player, currentExtraction)
            },
            prepareConfirmedOwner = { player, extraction, tick ->
                playerRuntime.prepare(player)
                spectator.enforce(player, extraction, tick)
            },
        )
    }

    private val tick: SvoexTickUseCase by lazy {
        SvoexTickUseCase(
            server, config, channels, evacuationUi, spectator, squads,
            phase::isPlayerInsideActiveExtractionZone,
        )
    }

    private val lifecycle: SvoexPlayerLifecycleUseCase by lazy {
        SvoexPlayerLifecycleUseCase(
            logger, teams, spectator, kits, deathCards, dogTags, squadNotifier, squads, state,
            tickCounter = { tick.tickCounter },
            updateExtractionState = ::updateExtraction,
        )
    }

    private val poi: SvoexPoiUseCase by lazy {
        SvoexPoiUseCase(logger, deathCards, dogTags, channels, squads, state, ::updateExtraction)
    }

    val playerRuntime: SvoexPlayerRuntimeUseCase by lazy {
        SvoexPlayerRuntimeUseCase(state, lifecycle, operationMaps, poi, spawn, spectator)
    }

    val phase: SvoexPhaseUseCase by lazy {
        SvoexPhaseUseCase(
            server, config, notification, squads, transition, ::updateExtraction,
            refreshOperationMapsForAllSquads = operationMaps::refreshAllSquads,
            clearReviveChannels = { channels.clear(SvoexChannelAction.REVIVE, "evacuation_started") },
            finishMatch = { finishGame(null) },
        )
    }

    fun tick(current: GameServerState.InGame, extraction: ExtractionMatchState) = tick.tick(current, extraction)
    fun resetTick() = tick.reset()
    fun clearPresentation(reason: String, dropTag: Boolean) = tick.clearMatchPresentation(reason, dropTag)
    fun prepareWorld(extraction: ExtractionMatchState) = world.prepare(extraction)
    fun repairWorld(mapId: String): Boolean = world.repairFromDefinition(mapId)
    private fun currentGame(): OngoingGame? = (state() as? GameServerState.InGame)?.game
}
