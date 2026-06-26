package ru.lavafrai.svogame.gameMod.bootstrap.runtime

import ru.lavafrai.svogame.gameMod.svoex.runtime.SvoexRuntimeComponents
import com.mojang.logging.LogUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.server.ServerStoppingEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.gameMod.shared.api.events.GameEndedEvent
import ru.lavafrai.svogame.gameMod.shared.api.events.GameResumedEvent
import ru.lavafrai.svogame.gameMod.shared.platform.ServerNotificationGateway
import ru.lavafrai.svogame.gameMod.bootstrap.SvoGameMod
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.gameMod.ctf.model.*
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.MatchState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.lifecycle.MatchLifecycleUseCase
import ru.lavafrai.svogame.gameMod.shared.lifecycle.MatchCompletionUseCase
import ru.lavafrai.svogame.gameMod.shared.lifecycle.MatchStateStore
import ru.lavafrai.svogame.gameMod.shared.platform.MinecraftServerDispatcher
import ru.lavafrai.svogame.gameMod.shared.platform.ServerBossBarTask
import ru.lavafrai.svogame.gameMod.bootstrap.controllers.MatchController
import ru.lavafrai.svogame.gameMod.svoex.kit.ExtractionKitService
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagListener
import ru.lavafrai.svogame.gameMod.ctf.usecases.CtfMatchRuntimeCoordinator
import ru.lavafrai.svogame.gameMod.common.network.EventServerCommandRouter
import ru.lavafrai.svogame.gameMod.common.restarter.ServerRestarter
import ru.lavafrai.svogame.gameMod.common.startup.StartupConnector
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import kotlinx.datetime.Clock
import ru.lavafrai.svogame.gameMod.ctf.listeners.OvertimeGameListener
import ru.lavafrai.svogame.gameMod.ctf.listeners.SafezoneListener
import ru.lavafrai.svogame.gameMod.ctf.listeners.CtfServerGameListener
import ru.lavafrai.svogame.gameMod.svoex.listeners.SvoexServerGameListener
import ru.lavafrai.svogame.gameMod.svoex.listeners.ExtractionAuthoringListener
import ru.lavafrai.svogame.gameMod.svoex.listeners.SvoexPoiInteractionListener
import ru.lavafrai.svogame.gameMod.svoex.usecases.SvoexStateHydrationUseCase
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockRef
import ru.lavafrai.svogame.gameMod.svoex.model.withExtractionState
import ru.lavafrai.svogame.gameMod.ctf.listeners.TeamListener
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.shared.modes.EventServerCapabilitiesPublisher
import ru.lavafrai.svogame.gameMod.shared.modes.GameModeRegistry
import ru.lavafrai.svogame.gameMod.common.network.NetworkConnector
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.EventServerPurpose
import net.minecraft.world.item.ItemStack
import net.minecraft.world.entity.Entity
import java.util.UUID

/**
 * Executes the stateful match workflow. Forge listeners and public APIs enter through
 * [MatchController]; this class owns the actual mode-agnostic runtime operations.
 */
/**
 * Bootstrap-owned lifecycle host. It coordinates transport, persisted lifecycle
 * state and mode registration; gameplay is delegated to mode use cases.
 */
class EventServerRuntime(
    val server: MinecraftServer,
    private val controller: MatchController,
): KoinComponent {
    private val logger = LogUtils.getLogger()
    private val runtimeJob = SupervisorJob()
    private val scope = CoroutineScope(runtimeJob + MinecraftServerDispatcher(server))
    private val restarter by inject<ServerRestarter>()
    private val startup by inject<StartupConnector>()
    private val network by inject<NetworkConnector>()
    private val capabilitiesPublisher by inject<EventServerCapabilitiesPublisher>()
    private val config by inject<ServerConfig>()
    private val transportScope by inject<CoroutineScope>()
    private val stateStore = MatchStateStore()
    var state: GameServerState
        get() = stateStore.require()
        private set(value) = stateStore.replace(value)
    val teams by inject<TeamManager>()
    val notification by inject<ServerNotificationGateway>()
    private val lifecycle = MatchLifecycleUseCase(
        stateStore = stateStore,
        logger = logger,
        persistState = network::storeState,
        clearPersistedState = network::clearState,
        publishCapabilities = capabilitiesPublisher::publish,
        postEvent = MinecraftForge.EVENT_BUS::post,
        phaseName = { inGame -> inGame.ctfState?.phase?.name },
    )
    private val bossBarTask = ServerBossBarTask(server)
    private val matchCompletion by lazy {
        MatchCompletionUseCase(
            scope = scope,
            logger = logger,
            currentState = { state },
            announceOutcome = ::announceMatchOutcome,
            beforeTransitionToIdle = ::cleanUpFinishedMatch,
            postGameEnded = { game, winner -> MinecraftForge.EVENT_BUS.post(GameEndedEvent(game, winner)) },
            transitionToIdle = { turnState(GameServerState.Idle) },
            respondGameFinished = network::respondGameFinished,
        )
    }

    private val svoex by lazy {
        SvoexRuntimeComponents(
            scope = scope,
            server = server,
            config = config,
            logger = logger,
            teams = teams,
            notification = notification,
            startup = startup,
            state = { state },
            transition = ::turnState,
            prepareGame = ::onPrepareGame,
            finishGame = ::finishGame,
            isSingleplayerDevelopment = ::isSingleplayerDevelopment,
        )
    }

    private val ctfRuntime by lazy {
        CtfMatchRuntimeCoordinator(
            scope = scope,
            server = server,
            teams = teams,
            config = config,
            logger = logger,
            notification = notification,
            bossBars = bossBarTask,
            state = { state },
            transition = ::turnState,
            finish = ::finishGame,
            postFlagStandUpdated = MinecraftForge.EVENT_BUS::post,
        )
    }

    private val registeredForgeListeners = mutableListOf<Any>()
    private var commandRouterJob: Job? = null
    private val commandRouter by lazy {
        EventServerCommandRouter(
            scope = scope,
            network = network,
            handlers = EventServerCommandRouter.Handlers(
                wipe = { onWipeRequest(it.request) },
                prepareGame = { onPrepareGame(it.request) },
                addPlayer = { onAddPlayer(it.request) },
                editStop = { onEditStop(it.request) },
            ),
        )
    }

    fun isStateInitialized(): Boolean {
        return stateStore.isInitialized()
    }

    fun isCtfActive(): Boolean = ActiveModeGuard.isCtfActive()
    fun isExtractionActive(): Boolean = ActiveModeGuard.isExtractionActive()

    fun isSingleplayerDevelopment(): Boolean = !server.isDedicatedServer && config.singleplayerDevelopment

    fun startLocalExtractionEdit(player: ServerPlayer, mapId: String): Result<Unit> {
        return svoex.localSessions.startEdit(player, mapId)
    }

    fun startLocalExtractionMatch(player: ServerPlayer, mapId: String): Result<Unit> {
        return svoex.localSessions.startMatch(player, mapId)
    }

    fun stopLocalExtractionSession(): Result<Unit> {
        return svoex.localSessions.stop()
    }

    fun giveLocalOperationMap(player: ServerPlayer): Result<Int> =
        svoex.development.giveOperationMap(player)

    init {
        logger.info("[${SvoGameMod.MOD_ID}] SVOEX runtime use cases initialized")
        ExtractionKitService.configure(config.extraction.kitsPath)
        MinecraftForge.EVENT_BUS.register(this)
        logger.info("[${SvoGameMod.MOD_ID}] Listener registered: EventServerRuntime")
        registerForgeListener(CtfServerGameListener(controller))
        registerForgeListener(SvoexServerGameListener(controller))
        registerForgeListener(FlagListener(controller))
        registerForgeListener(ExtractionAuthoringListener(controller))
        registerForgeListener(SvoexPoiInteractionListener(controller))
        logger.info("[SVOEX] Listener registered: CtfServerGameListener, SvoexServerGameListener")
        registerForgeListener(OvertimeGameListener(controller))
        logger.info("[SVOEX] Listener registered: OvertimeGameListener")
        registerForgeListener(TeamListener(controller))
        logger.info("[SVOEX] Listener registered: TeamListener")
        
        try {
            registerForgeListener(SafezoneListener(controller))
            logger.info("[SVOEX] Listener registered: SafezoneListener")
            logger.info("[${SvoGameMod.MOD_ID}] SafezoneListener registered successfully")
        } catch (e: Exception) {
            logger.error("[${SvoGameMod.MOD_ID}] Failed to register SafezoneListener", e)
        }

    }

    fun onServerStarting() {
        logger.info("Server started event received")

        val rawLoadedState = network.loadStateOrNull()
        val loadedState = hydrateExtractionState(rawLoadedState)
        this.state = loadedState
        if (loadedState != rawLoadedState) {
            network.storeState(loadedState)
        }
        ActiveModeGuard.setFromState(loadedState)
        capabilitiesPublisher.publish(loadedState)
        logger.info("Loaded saved state: $loadedState")
        when (loadedState) {
            is GameServerState.AwaitingWipe -> {
                logger.info("Server was awaiting pregame wipe response. Requesting wipe and restarting.")
                network.respondWipeCompleted()
                if (loadedState.purpose == EventServerPurpose.MAP_EDIT) {
                    val editSessionId = UUID.randomUUID()
                    logger.info("[SVOEX] Entering extraction map edit mode editSessionId=$editSessionId")
                    turnState(
                        GameServerState.EditingMap(
                            map = loadedState.map,
                            modeId = loadedState.modeId,
                            editSessionId = editSessionId,
                        )
                    )
                } else {
                    turnState(GameServerState.Idle)
                }
            }
            is GameServerState.InGame -> {
                // Re-arm timers according to the saved game timeline
                logger.info("Game was restored from storage. Firing GameResumedEvent.")
                MinecraftForge.EVENT_BUS.post(GameResumedEvent(loadedState.game))
                scheduleJobsForCurrentState()
            }
            else -> {}
        }

        if (commandRouterJob == null) {
            commandRouterJob = commandRouter.start()
        }
    }

    fun onWipeRequest(request: PregameWipeRequest) {
        logger.info("Received wipe request $request")
        val mode = GameModeRegistry.get(request.modeId)
        if (mode == null) {
            logger.warn("Cannot wipe for unknown game mode: ${request.modeId}")
            network.respondWipe(success = false, message = "Unknown game mode: ${request.modeId.value}")
            return
        }
        val validationFailure = mode.validateStart(request.map, request.matchBootSpec).exceptionOrNull()
        if (validationFailure != null) {
            logger.warn("Cannot wipe for game mode ${request.modeId}: ${validationFailure.message}")
            network.respondWipe(
                success = false,
                message = validationFailure.message ?: "Mode ${request.modeId.value} cannot be started",
            )
            return
        }
        logger.info("[SVOEX] Received wipe request purpose=${request.purpose}")
        startup.requestWipe(request.map, request.modeId, request.matchBootSpec, request.purpose)
        turnState(GameServerState.AwaitingWipe(request.map, request.modeId, request.purpose))
        restarter.requestRestart()
    }

    fun onEditStop(request: ru.lavafrai.svogame.shared.models.requests.EditStopRequest) {
        val currentState = state
        if (currentState !is GameServerState.EditingMap) {
            logger.warn("[SVOEX] Cannot stop edit mode while state=$currentState")
            network.respondEditStopped(success = false, message = "Server is not in map edit mode")
            return
        }

        logger.info("[SVOEX] Leaving extraction map edit mode editSessionId=${currentState.editSessionId} reason=${request.reason}")
        turnState(GameServerState.Idle)
        network.respondEditStopped(success = true, message = null)
    }

    fun onPrepareGame(request: PrepareGameRequest) {
        logger.info("Received prepare game request: $request")
        if (state !is GameServerState.Idle) {
            logger.warn("Cannot prepare game while not in Idle state, current state: $state")
            network.respondGamePrepared(success = false, message = "Server is not in Idle state", ongoingGame = null)
            return
        }
        val mode = GameModeRegistry.get(request.modeId)
        if (mode == null) {
            logger.warn("Cannot prepare game for unknown game mode: ${request.modeId}")
            network.respondGamePrepared(success = false, message = "Unknown game mode: ${request.modeId.value}", ongoingGame = null)
            return
        }
        val now = Clock.System.now()
        val mapInfo = startup.loadMapInfo()
        if (mapInfo !is MapInfoResult.Success) {
            logger.warn("Cannot prepare game, map info load failed: $mapInfo")
            network.respondGamePrepared(success = false, message = "Map info load failed: ${(mapInfo as MapInfoResult.Error).errorMessage}", ongoingGame = null)
            return
        }
        if (request.modeId == GameModeIds.EXTRACTION) {
            prepareExtractionGame(request, now, mapInfo)
            return
        }
        val prepared = ctfRuntime.prepare(request, now, mapInfo)
        network.respondGamePrepared(success = true, message = null, ongoingGame = prepared.game)
        prepareCtfWorld()
        turnState(prepared.state)
    }

    private fun prepareExtractionGame(
        request: PrepareGameRequest,
        now: kotlinx.datetime.Instant,
        mapInfo: MapInfoResult.Success,
    ) {
        svoex.matchStart.prepare(now, mapInfo, request.matchBootSpec ?: startup.loadBootSpec())
            .onSuccess { prepared ->
                svoex.resetTick()
                network.respondGamePrepared(success = true, message = null, ongoingGame = prepared.game)
                prepareExtractionWorld(prepared.extraction)
                logger.info("[SVOEX] Match state created phase=${prepared.extraction.phase}")
                turnState(prepared.state)
            }
            .onFailure { error ->
                logger.warn("[SVOEX] Cannot prepare extraction match: ${error.message}")
                network.respondGamePrepared(success = false, message = error.message, ongoingGame = null)
            }
    }

    fun onAddPlayer(request: AddPlayerRequest) {
        logger.info("Received add player request: $request")
        val currentState = state
        if (currentState !is GameServerState.InGame) {
            logger.warn("Cannot add player while not in InGame state, current state: $currentState")
            network.respondAddPlayer(success = false, message = "Server is not in InGame state")
            return
        }

        if (currentState.game.modeId != GameModeIds.CTF) {
            val message = "AddPlayer is supported only by CTF runtime"
            logger.warn("Cannot add CTF player while active mode is ${currentState.game.modeId}")
            network.respondAddPlayer(success = false, message = message)
            return
        }

        val result = ctfRuntime.addPlayer(currentState, request)
        result.fold(
            onSuccess = { network.respondAddPlayer(success = true, message = null) },
            onFailure = { error -> network.respondAddPlayer(success = false, message = error.message) },
        )
    }

    fun beginGameOrTechnicalDefeat(game: OngoingGame) {
        ctfRuntime.begin(game)
    }

    private fun turnState(nextState: GameServerState) {
        val state = lifecycle.transition(nextState, ::hydrateExtractionState)

        if (state is GameServerState.Idle) {
            teams.clearAllSvoTeams()
        }

        cancelTimers()
        scheduleJobsForCurrentState()
        if (state !is GameServerState.InGame || state.game.modeId != GameModeIds.CTF) {
            clearCtfBoundaryWarnings()
        }

        if (state is GameServerState.InGame && state.game.modeId == GameModeIds.CTF && state.phase == GamePhase.Game) {
            ctfRuntime.spawnFlagWhenGamePhase()
        }
    }

    private val svoexStateHydration by lazy { SvoexStateHydrationUseCase(logger) }

    private fun hydrateExtractionState(state: GameServerState): GameServerState =
        svoex.stateHydration.hydrate(state)

    private fun scheduleJobsForCurrentState() {
        val current = state
        if (current !is GameServerState.InGame) return
        if (current.game.modeId == GameModeIds.EXTRACTION) {
            svoex.phaseScheduling.resume(current)
            return
        }
        if (current.game.modeId == GameModeIds.CTF) ctfRuntime.schedule(current)
    }

    private fun cancelTimers() {
        ctfRuntime.cancel()
        svoex.phaseScheduling.cancel()
    }

    @SubscribeEvent
    fun onServerStopping(event: ServerStoppingEvent) {
        if (event.server !== server) return
        cancelTimers()
        commandRouterJob?.cancel()
        commandRouterJob = null
        transportScope.cancel()
        unregisterForgeListeners()
        controller.closeRuntimeAccess()
        runtimeJob.cancel()
        MinecraftForge.EVENT_BUS.unregister(this)
    }

    private fun registerForgeListener(listener: Any) {
        MinecraftForge.EVENT_BUS.register(listener)
        registeredForgeListeners += listener
    }

    private fun unregisterForgeListeners() {
        registeredForgeListeners.forEach(MinecraftForge.EVENT_BUS::unregister)
        registeredForgeListeners.clear()
    }

    @SubscribeEvent
    fun onServerTick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        if (isCtfActive()) {
            tickCtfBoundaryWarnings()
        } else if (ctfRuntime.hasBoundaryWarnings()) {
            clearCtfBoundaryWarnings()
        }

        if (!isExtractionActive()) return
        val current = state as? GameServerState.InGame ?: return
        val extraction = current.extractionState ?: return

        svoex.tick(current, extraction)
    }

    private fun tickCtfBoundaryWarnings() {
        (state as? GameServerState.InGame)?.let(ctfRuntime::tickBoundary)
    }

    private fun clearCtfBoundaryWarnings() {
        ctfRuntime.clearBoundary()
    }

    private fun prepareCtfWorld() {
        ctfRuntime.prepareWorld()
    }

    private fun prepareExtractionWorld(extractionState: ExtractionMatchState) {
        svoex.prepareWorld(extractionState)
    }

    fun repairExtractionIndexedBlocksFromDefinition(mapId: String): Boolean {
        return svoex.repairWorld(mapId)
    }


    fun preparePlayer(player: ServerPlayer) {
        val current = state as? GameServerState.InGame ?: return
        when (current.game.modeId) {
            GameModeIds.EXTRACTION -> svoex.playerRuntime.prepare(player)
            GameModeIds.CTF -> ctfRuntime.prepareExistingPlayer(player, current.game)
            else -> Unit
        }
    }

    fun handleExtractionPlayerJoin(player: ServerPlayer) =
        svoex.playerRuntime.onJoin(player)

    fun useExtractionIntel(player: ServerPlayer, stack: ItemStack): Boolean =
        svoex.playerRuntime.useIntel(player, stack)

    fun finishGame(wonTeam: SvoTeam?) {
        matchCompletion.finish(wonTeam)
    }

    private fun announceMatchOutcome(game: OngoingGame, wonTeam: SvoTeam?) {
        if (game.modeId == GameModeIds.CTF) {
            ctfRuntime.announceOutcome(wonTeam)
            return
        }
        notification.sendGenericMessage(if (wonTeam == null) "Game ended in a draw" else "Game ended")
    }

    private fun cleanUpFinishedMatch(game: OngoingGame) {
        if (game.modeId != GameModeIds.EXTRACTION) return
        svoex.clearPresentation("match_finished", dropTag = false)
    }

    fun getOngoingGameOrNull(): OngoingGame? {
        return (state as? GameServerState.InGame)?.game
    }

    private fun updateExtractionState(transform: (ExtractionMatchState) -> ExtractionMatchState) {
        val current = state as? GameServerState.InGame ?: return
        val extraction = current.extractionState ?: return
        val updatedExtraction = transform(extraction)
        turnState(current.withExtractionState(updatedExtraction))
    }

    fun handleExtractionPlayerDeath(player: ServerPlayer) =
        svoex.playerRuntime.onDeath(player)

    fun handleExtractionPlayerLogout(player: ServerPlayer) =
        svoex.playerRuntime.onLogout(player)

    fun handleExtractionDogTagPickup(player: ServerPlayer, stack: ItemStack): Boolean =
        svoex.playerRuntime.pickUpDogTag(player, stack)

    fun handleExtractionIndexedBlockUse(
        player: ServerPlayer,
        blockRef: SvoexIndexedBlockRef,
        hand: InteractionHand,
    ): Boolean = svoex.playerRuntime.useIndexedBlock(player, blockRef, hand)

    fun teleportPlayerToSpawn(player: ServerPlayer) {
        val game = getOngoingGameOrNull() ?: return
        when (game.modeId) {
            GameModeIds.EXTRACTION -> {
                if (!svoex.playerRuntime.teleportToSpawn(player)) {
                    logger.warn("[SVOEX] Extraction spawn teleport skipped: extraction state is unavailable playerUuid=${player.uuid}")
                }
            }
            GameModeIds.CTF -> ctfRuntime.teleportPlayerToSpawn(player, game)
            else -> Unit
        }
    }

    fun shouldTeleportPlayerToSpawn(player: ServerPlayer): Boolean {
        val game = getOngoingGameOrNull() ?: return false
        return when (game.modeId) {
            GameModeIds.EXTRACTION -> svoex.playerRuntime.shouldTeleportToSpawn(player)
            GameModeIds.CTF -> true
            else -> false
        }
    }

    fun shouldCancelExtractionSpectatorInteraction(player: ServerPlayer): Boolean =
        svoex.playerRuntime.shouldCancelSpectatorInteraction(player)

    fun shouldCancelExtractionSpectatorTeleport(player: ServerPlayer): Boolean =
        svoex.playerRuntime.shouldCancelSpectatorTeleport(player)

    fun switchExtractionSpectatorTarget(player: ServerPlayer, direction: Int): Boolean =
        svoex.playerRuntime.switchSpectatorTarget(player, direction)

    fun updateDefenseFlagStand(coords: Coordinates?) {
        ctfRuntime.updateFlagStand(coords)
    }

    fun onCtfFlagRaised(player: net.minecraft.world.entity.player.Player) {
        ctfRuntime.onFlagRaised(player)
    }

    fun onCtfFlagDropped(player: net.minecraft.world.entity.player.Player) {
        ctfRuntime.onFlagDroppedBy(player)
    }

    fun onFlagDropped() {
        ctfRuntime.onFlagDropped()
    }

    fun onFlagPickedUp() {
        ctfRuntime.onFlagPickedUp()
    }

    fun onFlagDelivered() {
        ctfRuntime.onFlagDelivered()
    }

    companion object {

        private const val SUPERB_WARFARE_VEHICLE_PACKAGE = "com.atsuishio.superbwarfare.entity.vehicle."
        private const val DOG_TAG_OFFLINE_CUSTOM_MODEL_DATA = 1100
        private const val DOG_TAG_SQUAD_WIPE_CUSTOM_MODEL_DATA = 1200
        private const val DOG_TAG_UNKNOWN_CUSTOM_MODEL_DATA = 1300
    }
}

