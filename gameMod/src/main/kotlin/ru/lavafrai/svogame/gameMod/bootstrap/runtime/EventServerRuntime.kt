package ru.lavafrai.svogame.gameMod.bootstrap.runtime

import com.mojang.logging.LogUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.server.ServerStoppingEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.gameMod.bootstrap.SvoGameMod
import ru.lavafrai.svogame.gameMod.bootstrap.controllers.MatchController
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.common.network.EventServerCommandRouter
import ru.lavafrai.svogame.gameMod.common.network.NetworkConnector
import ru.lavafrai.svogame.gameMod.common.restarter.ServerRestarter
import ru.lavafrai.svogame.gameMod.common.startup.StartupConnector
import ru.lavafrai.svogame.gameMod.ctf.entity.FlagListener
import ru.lavafrai.svogame.gameMod.ctf.listeners.CtfServerGameListener
import ru.lavafrai.svogame.gameMod.ctf.listeners.OvertimeGameListener
import ru.lavafrai.svogame.gameMod.ctf.listeners.SafezoneListener
import ru.lavafrai.svogame.gameMod.ctf.listeners.TeamListener
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.ctf.model.ctfState
import ru.lavafrai.svogame.gameMod.ctf.usecases.CtfMatchRuntimeCoordinator
import ru.lavafrai.svogame.gameMod.shared.api.events.GameEndedEvent
import ru.lavafrai.svogame.gameMod.shared.api.events.GameResumedEvent
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.lifecycle.MatchCompletionUseCase
import ru.lavafrai.svogame.gameMod.shared.lifecycle.MatchLifecycleUseCase
import ru.lavafrai.svogame.gameMod.shared.lifecycle.MatchStateStore
import ru.lavafrai.svogame.gameMod.shared.modes.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.shared.modes.EventServerCapabilitiesPublisher
import ru.lavafrai.svogame.gameMod.shared.modes.GameModeRegistry
import ru.lavafrai.svogame.gameMod.shared.platform.MinecraftServerDispatcher
import ru.lavafrai.svogame.gameMod.shared.platform.ServerBossBarTask
import ru.lavafrai.svogame.gameMod.shared.platform.ServerNotificationGateway
import ru.lavafrai.svogame.gameMod.svoex.channel.SvoexChannelListener
import ru.lavafrai.svogame.gameMod.svoex.listeners.SvoexDogTagListener
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.gameMod.svoex.listeners.SvoexSpectatorListener
import ru.lavafrai.svogame.gameMod.svoex.map.ExtractionMapMarkerExporter
import ru.lavafrai.svogame.gameMod.svoex.usecases.ExtractionMatchRuntimeCoordinator
import ru.lavafrai.svogame.gameMod.svoex.usecases.ExtractionPhaseSkipResult
import ru.lavafrai.svogame.gameMod.svoex.usecases.ExtractionPhaseSnapshot
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.EditStopRequest
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import kotlinx.datetime.Clock

/** Bootstrap-owned lifecycle host. Extraction runtime was removed; CTF remains active. */
class EventServerRuntime(
    val server: MinecraftServer,
    private val controller: MatchController,
) : KoinComponent {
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
        phaseName = { inGame -> inGame.ctfState?.phase?.name ?: inGame.extractionState?.phase?.name },
    )
    private val bossBarTask = ServerBossBarTask(server)
    private val matchCompletion by lazy {
        MatchCompletionUseCase(
            scope = scope,
            logger = logger,
            currentState = { state },
            announceOutcome = ::announceMatchOutcome,
            beforeTransitionToIdle = {},
            postGameEnded = { game, winner -> MinecraftForge.EVENT_BUS.post(GameEndedEvent(game, winner)) },
            transitionToIdle = { turnState(GameServerState.Idle) },
            respondGameFinished = network::respondGameFinished,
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
    private val extractionRuntime by lazy {
        ExtractionMatchRuntimeCoordinator(logger, teams, config.extraction)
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

    init {
        MinecraftForge.EVENT_BUS.register(this)
        logger.info("[${SvoGameMod.MOD_ID}] Listener registered: EventServerRuntime")
        registerForgeListener(CtfServerGameListener(controller))
        registerForgeListener(FlagListener(controller))
        registerForgeListener(OvertimeGameListener(controller))
        registerForgeListener(TeamListener(controller))
        registerForgeListener(SvoexDogTagListener(controller))
        registerForgeListener(SvoexChannelListener(controller, config.extraction))
        registerForgeListener(SvoexSpectatorListener(controller))

        try {
            registerForgeListener(SafezoneListener(controller))
            logger.info("[${SvoGameMod.MOD_ID}] SafezoneListener registered successfully")
        } catch (e: Exception) {
            logger.error("[${SvoGameMod.MOD_ID}] Failed to register SafezoneListener", e)
        }
    }

    fun isStateInitialized(): Boolean = stateStore.isInitialized()
    fun isCtfActive(): Boolean = ActiveModeGuard.isCtfActive()

    fun onServerStarting() {
        logger.info("Server started event received")
        val loadedState = network.loadStateOrNull()
        this.state = loadedState
        ActiveModeGuard.setFromState(loadedState)
        capabilitiesPublisher.publish(loadedState)
        logger.info("Loaded saved state: $loadedState")

        when (loadedState) {
            is GameServerState.AwaitingWipe -> {
                logger.info("Server was awaiting pregame wipe response. Requesting wipe and restarting.")
                network.respondWipeCompleted()
                turnState(GameServerState.Idle)
            }
            is GameServerState.InGame -> {
                logger.info("Game was restored from storage. Firing GameResumedEvent.")
                MinecraftForge.EVENT_BUS.post(GameResumedEvent(loadedState.game))
                scheduleJobsForCurrentState()
            }
            else -> Unit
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
        startup.requestWipe(request.map, request.modeId, request.matchBootSpec, request.purpose)
        turnState(GameServerState.AwaitingWipe(request.map, request.modeId, request.purpose))
        restarter.requestRestart()
    }

    fun onEditStop(request: EditStopRequest) {
        val currentState = state
        if (currentState !is GameServerState.EditingMap) {
            logger.warn("Cannot stop edit mode while state=$currentState")
            network.respondEditStopped(success = false, message = "Server is not in map edit mode")
            return
        }

        logger.info("Leaving map edit mode editSessionId=${currentState.editSessionId} reason=${request.reason}")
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
        when (request.modeId) {
            GameModeIds.CTF -> {
                val prepared = ctfRuntime.prepare(request, now, mapInfo)
                network.respondGamePrepared(success = true, message = null, ongoingGame = prepared.game)
                ctfRuntime.prepareWorld()
                turnState(prepared.state)
            }
            GameModeIds.EXTRACTION -> {
                val prepared = extractionRuntime.prepare(request, now, mapInfo)
                network.respondGamePrepared(success = true, message = null, ongoingGame = prepared.game)
                extractionRuntime.prepareWorld(prepared.state)
                turnState(prepared.state)
            }
            else -> {
                val message = "Mode ${request.modeId.value} runtime is not available in gameMod"
                logger.warn("Cannot prepare unsupported mode: $message")
                network.respondGamePrepared(success = false, message = message, ongoingGame = null)
            }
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
        val previousState = if (stateStore.isInitialized()) state else null
        val state = lifecycle.transition(nextState) { it }

        if (state is GameServerState.Idle) {
            teams.clearAllSvoTeams()
        }

        cancelTimers()
        scheduleJobsForCurrentState()
        if (state !is GameServerState.InGame || state.game.modeId != GameModeIds.CTF) {
            ctfRuntime.clearBoundary()
        }

        if (state is GameServerState.InGame && state.game.modeId == GameModeIds.CTF && state.ctfState?.phase == GamePhase.Game) {
            ctfRuntime.spawnFlagWhenGamePhase()
        }

        val previousWasExtraction = previousState is GameServerState.InGame && previousState.game.modeId == GameModeIds.EXTRACTION
        val currentIsExtraction = state is GameServerState.InGame && state.game.modeId == GameModeIds.EXTRACTION
        if (previousWasExtraction || currentIsExtraction) {
            ExtractionMapMarkerExporter.broadcastMarkers(server, state)
        }
    }

    private fun scheduleJobsForCurrentState() {
        val current = state
        if (current !is GameServerState.InGame) return
        when (current.game.modeId) {
            GameModeIds.CTF -> ctfRuntime.schedule(current)
            GameModeIds.EXTRACTION -> extractionRuntime.schedule(current)
        }
    }

    private fun cancelTimers() {
        ctfRuntime.cancel()
        extractionRuntime.cancel()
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
        val current = state as? GameServerState.InGame
        if (isCtfActive()) {
            current?.let(ctfRuntime::tickBoundary)
        } else if (ActiveModeGuard.isExtractionActive()) {
            current?.let { inGame ->
                val result = extractionRuntime.tick(inGame)
                result.nextState?.let(::turnState)
                if (result.finishMatch) finishGame(null)
            }
            if (ctfRuntime.hasBoundaryWarnings()) ctfRuntime.clearBoundary()
        } else if (ctfRuntime.hasBoundaryWarnings()) {
            ctfRuntime.clearBoundary()
        }
    }

    fun getExtractionPhaseSnapshot(): ExtractionPhaseSnapshot? =
        (state as? GameServerState.InGame)
            ?.takeIf { it.game.modeId == GameModeIds.EXTRACTION }
            ?.let(extractionRuntime::phaseSnapshot)

    fun skipExtractionPhase(): ExtractionPhaseSkipResult? {
        val current = state as? GameServerState.InGame ?: return null
        if (current.game.modeId != GameModeIds.EXTRACTION) return null
        val result = extractionRuntime.skipPhase(current)
        result.nextState?.let(::turnState)
        if (result.finishMatch) finishGame(null)
        return result
    }

    fun preparePlayer(player: ServerPlayer) {
        val current = state as? GameServerState.InGame ?: return
        when (current.game.modeId) {
            GameModeIds.CTF -> ctfRuntime.prepareExistingPlayer(player, current.game)
            GameModeIds.EXTRACTION -> extractionRuntime.prepareExistingPlayer(player, current.game)
        }
    }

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

    fun getOngoingGameOrNull(): OngoingGame? = (state as? GameServerState.InGame)?.game

    fun teleportPlayerToSpawn(player: ServerPlayer) {
        val game = getOngoingGameOrNull() ?: return
        if (game.modeId == GameModeIds.CTF) {
            ctfRuntime.teleportPlayerToSpawn(player, game)
        }
    }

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
}
