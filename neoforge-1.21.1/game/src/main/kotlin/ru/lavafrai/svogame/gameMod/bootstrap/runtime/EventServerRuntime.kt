package ru.lavafrai.svogame.gameMod.bootstrap.runtime

import com.mojang.logging.LogUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import java.io.File
import kotlinx.coroutines.cancel
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.scores.ScoreHolder
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.tick.ServerTickEvent
import net.neoforged.neoforge.event.server.ServerStoppingEvent
import net.neoforged.bus.api.SubscribeEvent
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.gameMod.bootstrap.SvoGameMod
import ru.lavafrai.svogame.gameMod.bootstrap.controllers.MatchController
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.common.network.EventServerCommandRouter
import ru.lavafrai.svogame.gameMod.common.network.NetworkConnector
import ru.lavafrai.svogame.gameMod.common.restarter.ServerRestarter
import ru.lavafrai.svogame.gameMod.common.startup.StartupConnector
import ru.lavafrai.svogame.gameMod.common.startup.BoundaryCatalog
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
import ru.lavafrai.svogame.gameMod.common.map.CommonMapServerState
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
import ru.lavafrai.svogame.shared.redis.VoiceSquads
import kotlinx.datetime.Clock
import ru.lavafrai.svogame.gameMod.trigger.TriggerMode
import net.minecraft.network.chat.Component
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.entity.player.PlayerRespawnPositionEvent
import ru.lavafrai.svogame.gameMod.common.bounds.MatchBoundary
import ru.lavafrai.svogame.gameMod.common.bounds.preparing
import ru.lavafrai.svogame.gameMod.trigger.TriggerMatch
import ru.lavafrai.svogame.gameMod.common.replay.MatchReplayRecording
import ru.lavafrai.svogame.shared.models.match.MatchResult
import ru.lavafrai.svogame.shared.models.match.TriggerSides
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.requests.CancelTriggerRequest
import ru.lavafrai.svogame.gameMod.shared.modes.forMatch
import ru.lavafrai.svogame.gameMod.shared.modes.values
import ru.lavafrai.svogame.gameMod.shared.data.withGame
import ru.lavafrai.svogame.shared.models.MapCatalog
import ru.lavafrai.svogame.shared.models.MapArchive
import kotlinx.serialization.json.*
import kotlinx.serialization.encodeToString
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.MapEdit
import ru.lavafrai.svogame.shared.models.responses.EditStopResponse
import java.nio.file.Path
import java.nio.file.Files
import kotlin.time.Duration.Companion.seconds

/** Owns lifecycle, networking and the active mode on one event server. */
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

    private val boundary by lazy { MatchBoundary(server, config, logger, returnToSpawn = ::teleportPlayerToSpawn) }
    private val matchReplay = MatchReplayRecording(server, logger, config.reportArchive)
    private var trigger: TriggerMatch? = null
    private var preparedSpec: ru.lavafrai.svogame.shared.models.match.MatchBootSpec? = null
    val currentTrigger: TriggerMatch? get() = trigger
    // Transient, server-thread only. This directory must never enter a checkpoint or team assignment.
    var voiceSquads: VoiceSquads? = null
        private set

    private val lifecycle = MatchLifecycleUseCase(
        stateStore = stateStore,
        logger = logger,
        persistState = network::storeState,
        clearPersistedState = network::clearState,
        publishCapabilities = capabilitiesPublisher::publish,
        postEvent = NeoForge.EVENT_BUS::post,
        phaseName = { inGame ->
            if (inGame.game.modeId == GameModeIds.TRIGGER) {
                TriggerMode.phase(inGame)
            } else inGame.ctfState?.phase?.name ?: inGame.extractionState?.phase?.name
        },
    )
    private val bossBarTask = ServerBossBarTask(server)
    private val matchCompletion by lazy {
        MatchCompletionUseCase(
            scope = scope,
            logger = logger,
            currentState = { state },
            announceOutcome = ::announceMatchOutcome,
            beforeTransitionToIdle = { matchReplay.stop() },
            postGameEnded = { game, winner -> NeoForge.EVENT_BUS.post(GameEndedEvent(game, winner)) },
            transitionToIdle = { turnState(GameServerState.Idle) },
            respondGameFinished = network::respondGameFinished,
            responseDelay = config.resultDelaySeconds.seconds,
        )
    }
    private val ctfRuntime by lazy {
        CtfMatchRuntimeCoordinator(
            scope = scope,
            server = server,
            teams = teams,
            logger = logger,
            notification = notification,
            bossBars = bossBarTask,
            state = { state },
            transition = ::turnState,
            finish = ::finishGame,
            postFlagStandUpdated = NeoForge.EVENT_BUS::post,
        )
    }
    private val extractionRuntime by lazy {
        ExtractionMatchRuntimeCoordinator(logger, teams, config.extraction)
    }

    private val registeredGameListeners = mutableListOf<Any>()
    private var commandRouterJob: Job? = null
    private val commandRouter by lazy {
        EventServerCommandRouter(
            scope = scope,
            network = network,
            logger = logger,
            handlers = EventServerCommandRouter.Handlers(
                wipe = { onWipeRequest(it.request) },
                prepareGame = { onPrepareGame(it.request) },
                addPlayer = { onAddPlayer(it.request) },
                voiceSquads = { command ->
                    val snapshot = command.snapshot
                    val game = getOngoingGameOrNull()
                    if (game?.gameId == snapshot.matchId && game.result == null && snapshot != voiceSquads) {
                        voiceSquads = snapshot.copy(members = java.util.Map.copyOf(snapshot.members))
                    }
                },
                editStop = { onEditStop(it.request) },
                captureReportRecording = { command ->
                    network.respondReportRecordingCapture(matchReplay.captureReport(command.request))
                },
                lookupReportRecording = { command ->
                    network.respondReportRecordingCapture(matchReplay.lookupReport(command.request))
                },
                markReportRecording = { command ->
                    network.respondReportRecordingMark(matchReplay.markReport(command.request))
                },
                abandonReportRecording = { command ->
                    network.respondReportRecordingMark(matchReplay.abandonReport(command.request))
                },
                exportReportRecording = { command ->
                    network.respondReportRecordingExport(matchReplay.exportReport(command.request))
                },
                cancelTrigger = { command ->
                    val request = command.request
                    val result = runCatching { controlMatch(request) }
                    network.respondCancelTrigger(request.requestId, result.isSuccess, result.exceptionOrNull()?.message)
                },
            ),
        )
    }

    init {
        NeoForge.EVENT_BUS.register(this)
        logger.info("[${SvoGameMod.MOD_ID}] Listener registered: EventServerRuntime")
        registerGameListener(CtfServerGameListener(controller))
        registerGameListener(FlagListener(controller))
        registerGameListener(OvertimeGameListener(controller))
        registerGameListener(TeamListener(controller, config.ctf))
        registerGameListener(SvoexDogTagListener(controller))
        registerGameListener(SvoexChannelListener(controller, config.extraction))
        registerGameListener(SvoexSpectatorListener(controller))

        try {
            registerGameListener(SafezoneListener(controller))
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
        logger.info("Loaded saved state: {}", loadedState.javaClass.simpleName)

        when (loadedState) {
            is GameServerState.AwaitingWipe -> {
                val prepared = runCatching {
                    startup.checkPrepared(loadedState.map, loadedState.modeId, loadedState.purpose,
                        loadedState.matchId, File(config.mapsConfigPath))
                }
                if (prepared.isFailure) {
                    logger.warn("World preparation did not match the requested session", prepared.exceptionOrNull())
                    turnState(GameServerState.Idle)
                    network.respondWipe(false, prepared.exceptionOrNull()?.message, loadedState.matchId)
                } else {
                    if (loadedState.purpose == EventServerPurpose.MAP_EDIT) {
                        val sessionId = prepared.getOrNull()?.matchId ?: java.util.UUID.randomUUID()
                        turnState(GameServerState.EditingMap(loadedState.map, loadedState.modeId, sessionId))
                    } else {
                        preparedSpec = prepared.getOrNull()
                        capabilitiesPublisher.preparedMatchId = loadedState.matchId
                        turnState(GameServerState.Idle)
                    }
                    network.respondWipeCompleted(loadedState.matchId)
                }
            }
            is GameServerState.InGame -> {
                logger.info("Game was restored from storage. Firing GameResumedEvent.")
                if (loadedState.game.modeId == GameModeIds.CTF) ctfRuntime.prepareWorld(loadedState.game)
                if (loadedState.game.modeId == GameModeIds.TRIGGER) {
                    val restored = TriggerMatch.restore(server, loadedState)
                    trigger = restored
                    restored.open()
                    restored.updateMap(loadedState)
                }
                NeoForge.EVENT_BUS.post(GameResumedEvent(loadedState.game))
                matchReplay.start(loadedState.game)
                scheduleJobsForCurrentState()
            }
            else -> Unit
        }

        deliverEditResult()
        if (commandRouterJob == null) {
            commandRouterJob = commandRouter.start()
        }
    }

    fun onWipeRequest(request: PregameWipeRequest) {
        fun respond(success: Boolean, message: String?) =
            network.respondWipe(success, message, request.matchBootSpec?.matchId?.toString())
        if (Files.exists(Path.of(MapEdit.JOB))) {
            respond(false, "Сервер завершает сохранение карты")
            return
        }
        logger.info("Received {} map request for {}", request.modeId, request.map.id)
        if (state !is GameServerState.Idle) {
            respond(false, "Cannot replace a running match")
            return
        }
        val mode = GameModeRegistry.get(request.modeId)
        if (mode == null) {
            logger.warn("Cannot wipe for unknown game mode: ${request.modeId}")
            respond(success = false, message = "Unknown game mode: ${request.modeId.value}")
            return
        }
        val validationFailure = if (request.purpose == EventServerPurpose.MAP_EDIT) null else mode.validateStart(request.map, request.matchBootSpec).exceptionOrNull()
        if (validationFailure != null) {
            logger.warn("Cannot wipe for game mode ${request.modeId}: ${validationFailure.message}")
            respond(
                success = false,
                message = validationFailure.message ?: "Mode ${request.modeId.value} cannot be started",
            )
            return
        }
        val error = runCatching {
            if (request.purpose == EventServerPurpose.MAP_EDIT) {
                val info = MapCatalog.read(File(config.mapsConfigPath), request.map)
                MapArchive.check(File(info.archivePath), limits = config.archives)
            } else if (request.modeId == GameModeIds.CTF && request.matchBootSpec != null) {
                val spec = requireNotNull(request.matchBootSpec)
                require(spec.modeId == request.modeId && spec.mapId == request.map)
                spec.roster.validateCtf()
                config.ctf.forMatch(spec)
                MapArchive.check(File(MapCatalog.read(File(config.mapsConfigPath), request.map).archivePath), limits = config.archives)
            } else if (request.modeId == GameModeIds.TRIGGER) {
                config.trigger.forMatch(request.matchBootSpec)
                val spec = requireNotNull(request.matchBootSpec)
                val info = startup.validateTriggerLoad(spec, File(config.mapsConfigPath), config.archives)
                ru.lavafrai.svogame.gameMod.trigger.TriggerTeams(server, requireNotNull(info.trigger), spec.roster)
            }
            startup.requestWipe(request.map, request.modeId, request.matchBootSpec, request.purpose) {
                turnState(GameServerState.AwaitingWipe(request.map, request.modeId, request.purpose,
                    request.matchBootSpec?.matchId?.toString()))
            }
        }.exceptionOrNull()
        if (error != null) {
            // transition() installs the in-memory state before SET. On an uncertain
            // write or a failed lock commit, restore Idle before accepting a new request.
            val staged = state is GameServerState.AwaitingWipe
            if (staged) {
                runCatching { turnState(GameServerState.Idle) }
                    .onFailure { logger.error("Could not clear pending map state after aborted start", it) }
            }
            logger.warn("Map request rejected before restart", error)
            respond(false, if (staged)
                "Не удалось сохранить запуск. Карта не заменена. Проверьте соединение и повторите команду."
            else error.message)
            return
        }
        restarter.requestRestart()
    }

    private fun controlMatch(request: CancelTriggerRequest) {
        val current = state as? GameServerState.InGame ?: error("Нет активного матча")
        val game = current.game
        require(game.gameId.toString() == request.matchId && game.result == null) { "Матч уже сменился" }
        when (request.action) {
            "cancel" -> {
                if (game.modeId != GameModeIds.TRIGGER)
                    state = current.withGame(game.copy(result = MatchResult(null, emptyMap(), "cancelled")))
                finishGame(null)
            }
            "skipprep" -> when (game.modeId) {
                GameModeIds.TRIGGER -> skipTriggerPreparation()
                GameModeIds.CTF -> {
                    require(current.ctfState?.phase == GamePhase.Preparation) { "Подготовка уже закончилась" }
                    ctfRuntime.begin(game)
                }
                else -> error("Действие недоступно")
            }
            "finish" -> when (game.modeId) {
                GameModeIds.TRIGGER -> {
                    val session = checkNotNull(trigger)
                    finishTrigger(session, session.manualResult(request.winner))
                }
                GameModeIds.CTF -> finishGame(when (request.winner) {
                    "attack" -> SvoTeam.Attack
                    "defense" -> SvoTeam.Defense
                    null -> null
                    else -> error("Неизвестная команда")
                })
                else -> error("Действие недоступно")
            }
            else -> error("Неизвестное действие")
        }
    }

    private fun deliverEditResult() {
        val response = MapEdit.result() ?: return
        try {
            network.respondEdit(response)
            Files.deleteIfExists(Path.of(MapEdit.RESULT))
        } catch (e: Exception) {
            logger.warn("Cannot confirm archive job, retrying", e)
            scope.launch {
                kotlinx.coroutines.delay(config.stateRetryMs)
                deliverEditResult()
            }
        }
    }

    fun onEditStop(request: EditStopRequest) {
        val current = state as? GameServerState.EditingMap
        if (request.requestId == null) {
            if (current != null && request.action == "stop") {
                turnState(GameServerState.Idle)
                network.respondEditStopped(true, null)
            } else network.respondEditStopped(false, "Server is not in map edit mode")
            return
        }
        val result = runCatching {
            if (request.action == "refresh") {
                capabilitiesPublisher.refresh(state)
                return@runCatching "Каталог карт обновлён"
            }
            require(!Files.exists(Path.of(MapEdit.JOB))) { "Уже выполняется сохранение" }
            if (request.action == "restore") {
                require(state is GameServerState.Idle && request.sessionId == null) { "Сервер занят" }
                require(request.target in MapEdit.backupNames()) { "Нет такой резервной копии" }
            } else {
                require(current != null && current.editSessionId.toString() == request.sessionId &&
                    current.map.id == request.map) { "Сессия редактирования уже изменилась" }
            }
            if (request.action in setOf("stop", "discard")) {
                turnState(GameServerState.Idle)
                return@runCatching "Редактор закрыт. Архив не изменён"
            }
            val catalog = File(config.mapsConfigPath)
            MapEdit.checkReferences(request, MapEdit.json.parseToJsonElement(catalog.readText()).jsonObject)
            if (request.action == "switch") {
                val editing = checkNotNull(current)
                val target = MapId(checkNotNull(request.target))
                require(target.id in request.affected)
                val next = MapCatalog.read(catalog, target)
                val old = MapCatalog.read(catalog, editing.map)
                require(old.extractPath == next.extractPath && next.archivePath == old.archivePath)
                val metadata = Path.of("mapinfo.json")
                val previous = Files.readString(metadata)
                MapEdit.write(metadata, MapEdit.json.encodeToString<MapInfoResult>(next))
                try {
                    turnState(editing.copy(map = target))
                } catch (e: Exception) {
                    MapEdit.write(metadata, previous)
                    runCatching { turnState(editing) }
                    throw e
                }
                return@runCatching "Выбрана карта ${target.id}. Мир не перезагружался"
            }
            require(server.isDedicatedServer && config.enabled)
            MapEdit.stage(request)
            logger.info("Queued offline map operation {} for {}", request.action, request.map)
            restarter.requestRestart()
            return
        }
        network.respondEdit(EditStopResponse(result.isSuccess,
            result.getOrNull() ?: result.exceptionOrNull()?.message, request.requestId), durable = request.action != "refresh")
    }

    fun onPrepareGame(request: PrepareGameRequest) {
        fun respond(success: Boolean, message: String?, ongoingGame: OngoingGame?) =
            network.respondGamePrepared(success, message, ongoingGame, request.gameId.toString())
        val running = state as? GameServerState.InGame
        if (running?.game?.gameId == request.gameId && running.game.modeId == request.modeId) {
            respond(true, null, running.game)
            return
        }
        logger.info("Preparing {} match {} with {} participants", request.modeId, request.gameId, request.players.size)
        if (state !is GameServerState.Idle) {
            logger.warn("Cannot prepare game while not in Idle state, current state: $state")
            respond(success = false, message = "Server is not in Idle state", ongoingGame = null)
            return
        }
        val mode = GameModeRegistry.get(request.modeId)
        if (mode == null) {
            logger.warn("Cannot prepare game for unknown game mode: ${request.modeId}")
            respond(success = false, message = "Unknown game mode: ${request.modeId.value}", ongoingGame = null)
            return
        }
        if (!config.testMode && (request.matchBootSpec != null || preparedSpec != null)) {
            val expected = preparedSpec
            if (expected == null || expected.matchId != request.gameId || expected.modeId != request.modeId ||
                request.matchBootSpec != expected) {
                respond(false, "Запуск отличается от подтверждённого при загрузке мира", null)
                return
            }
        }
        preparedSpec = null
        capabilitiesPublisher.preparedMatchId = null
        val now = Clock.System.now()
        val mapInfo = startup.loadMapInfo(java.io.File(config.mapsConfigPath))
        if (mapInfo !is MapInfoResult.Success) {
            logger.warn("Cannot prepare game, map info load failed: $mapInfo")
            respond(success = false, message = "Map info load failed: ${(mapInfo as MapInfoResult.Error).errorMessage}", ongoingGame = null)
            return
        }
        when (request.modeId) {
            GameModeIds.TRIGGER -> {
                val started = runCatching {
                    require(config.testMode || request.matchBootSpec != null) { "Нет подтверждённого запроса на карту" }
                    startTrigger(request, mapInfo).getOrThrow()
                }
                respond(started.isSuccess, started.exceptionOrNull()?.message, started.getOrNull())
            }
            GameModeIds.CTF -> {
                val invalid = BoundaryCatalog.validateCtf(mapInfo, server)
                if (invalid != null) {
                    logger.warn("Cannot prepare game: {}", invalid)
                    respond(success = false, message = invalid, ongoingGame = null)
                    return
                }
                val prepared = runCatching {
                    val spec = request.matchBootSpec
                    if (spec != null) {
                        require(spec.matchId == request.gameId && spec.mapId.id == mapInfo.mapId && spec.modeId == request.modeId)
                        spec.roster.validateCtf()
                        require(spec.roster.participants().toSet() == request.players.toSet())
                        require(spec.roster.sides.single { it.id == "attack" }.players == request.attackTeam)
                        require(spec.roster.sides.single { it.id == "defense" }.players == request.defenseTeam)
                        require(spec.roster.spectators == request.spectatorTeam)
                    }
                    val rules = config.ctf.forMatch(spec)
                    val base = spec ?: MatchBootSpec(request.gameId, request.modeId, MapId(mapInfo.mapId),
                        MatchRoster(listOf(MatchSide("attack", "Атака", request.attackTeam),
                            MatchSide("defense", "Оборона", request.defenseTeam)), request.spectatorTeam))
                    val effective = base.copy(modePayload = JsonObject(base.modePayload + ("rules" to rules.values())))
                    val prepared = ctfRuntime.prepare(request.copy(matchBootSpec = effective), now, mapInfo)
                    ctfRuntime.prepareWorld(prepared.game)
                    turnState(prepared.state)
                    prepared.game
                }
                respond(prepared.isSuccess, prepared.exceptionOrNull()?.message, prepared.getOrNull())
            }
            GameModeIds.EXTRACTION -> {
                val prepared = runCatching {
                    val session = extractionRuntime.prepare(request, now, mapInfo)
                    extractionRuntime.prepareWorld(session.state)
                    turnState(session.state)
                    session.game
                }
                respond(prepared.isSuccess, prepared.exceptionOrNull()?.message, prepared.getOrNull())
            }
            else -> {
                val message = "Mode ${request.modeId.value} runtime is not available in gameMod"
                logger.warn("Cannot prepare unsupported mode: $message")
                respond(success = false, message = message, ongoingGame = null)
            }
        }
    }

    fun startTrigger(request: PrepareGameRequest, info: MapInfoResult.Success): Result<OngoingGame> = runCatching {
        check(state is GameServerState.Idle) { "Матч уже идёт" }
        val session = TriggerMatch.create(server, request, info, config.trigger.forMatch(request.matchBootSpec))
        val initial = session.snapshot()
        try {
            session.open()
            trigger = session
            turnState(initial)
            initial.game
        } catch (e: Exception) {
            trigger = null
            session.close()
            teams.clearAllSvoTeams()
            state = GameServerState.Idle
            ActiveModeGuard.setIdle()
            throw e
        }
    }.onFailure { logger.warn("Trigger start rejected: {}", it.message) }

    /** Project only deliberate vanilla commands into the match, never a scoreboard reset on login. */
    fun onTeamJoin(team: String, targets: Collection<ScoreHolder>) {
        val session = trigger ?: return
        val game = getOngoingGameOrNull() ?: return
        if (game.modeId != GameModeIds.TRIGGER || game.result != null) return
        if (!session.joinScoreboardTeam(team, targets)) return
        saveRoster(session, null)
    }

    private fun saveRoster(session: TriggerMatch, request: AddPlayerRequest?) {
        val snapshot = session.snapshot()
        state = snapshot
        session.publishPresence()
        network.saveRoster(snapshot, request)
    }

    fun changeTriggerRoster(request: AddPlayerRequest, fromProxy: Boolean = false) {
        val session = checkNotNull(trigger) { "Нет матча trigger" }
        session.updateRoster(request)
        saveRoster(session, request.takeIf { fromProxy })
    }

    fun skipTriggerPreparation() {
        val session = checkNotNull(trigger) { "Нет матча trigger" }
        session.skipPreparation()
        turnState(session.snapshot())
    }

    fun onAddPlayer(request: AddPlayerRequest) {
        logger.info("Received add player request: $request")
        val currentState = state
        if (currentState !is GameServerState.InGame) {
            logger.warn("Cannot add player while not in InGame state, current state: $currentState")
            network.respondAddPlayer(success = false, message = "Server is not in InGame state", requestId = request.requestId)
            return
        }

        if (currentState.game.modeId == GameModeIds.TRIGGER) {
            runCatching { changeTriggerRoster(request, fromProxy = true) }
                .onFailure { network.respondAddPlayer(false, it.message, request.requestId) }
            return
        }
        if (currentState.game.modeId != GameModeIds.CTF) {
            val message = "AddPlayer request does not match the active mode"
            logger.warn("Cannot add CTF player while active mode is ${currentState.game.modeId}")
            network.respondAddPlayer(success = false, message = message, requestId = request.requestId)
            return
        }

        val result = runCatching { ctfRuntime.addPlayer(currentState, request).getOrThrow() }
        result.fold(
            onSuccess = { network.respondAddPlayer(success = true, message = null, requestId = request.requestId) },
            onFailure = { error -> network.respondAddPlayer(success = false, message = error.message, requestId = request.requestId) },
        )
    }

    fun beginGameOrTechnicalDefeat(game: OngoingGame) {
        ctfRuntime.begin(game)
    }

    private fun turnState(nextState: GameServerState) {
        val previous = if (isStateInitialized()) this.state as? GameServerState.InGame else null
        val state = lifecycle.transition(nextState) { it }
        if (state is GameServerState.InGame) {
            if (previous?.game?.gameId != state.game.gameId) matchReplay.start(state.game)
        } else {
            matchReplay.stop()
        }
        if (state !is GameServerState.InGame || state.game.gameId != voiceSquads?.matchId || state.game.result != null)
            voiceSquads = null
        if (state is GameServerState.InGame && previous != null && previous.game.gameId == state.game.gameId &&
            state.game.result == null && previous.preparing() && !state.preparing()) {
            boundary.endPreparation(state)
        }

        if (state is GameServerState.Idle) {
            trigger?.close()
            trigger = null
            teams.clearAllSvoTeams()
        }

        // Updating a CTF roster or flag is not a phase change. Preserve its deadlines and boss bars.
        val sameCtf = state is GameServerState.InGame && state.game.modeId == GameModeIds.CTF &&
            previous?.game?.gameId == state.game.gameId
        if (!sameCtf) cancelTimers()
        scheduleJobsForCurrentState()
        if (!ActiveModeGuard.usesWorldProtection()) boundary.clear()

        if (state is GameServerState.InGame && state.ctfState?.phase == GamePhase.Game &&
            (!sameCtf || previous?.ctfState?.phase != GamePhase.Game)) {
            ctfRuntime.spawnFlagWhenGamePhase()
        }

        CommonMapServerState.markersChanged()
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
        matchReplay.stop()
        matchReplay.shutdown()
        trigger?.let {
            saveTrigger(it, flush = true)
            it.close()
            trigger = null
        }
        boundary.clear()
        cancelTimers()
        commandRouterJob?.cancel()
        commandRouterJob = null
        network.close()
        transportScope.cancel()
        unregisterGameListeners()
        controller.closeRuntimeAccess()
        runtimeJob.cancel()
        NeoForge.EVENT_BUS.unregister(this)
    }

    private fun registerGameListener(listener: Any) {
        NeoForge.EVENT_BUS.register(listener)
        registeredGameListeners += listener
    }

    private fun unregisterGameListeners() {
        registeredGameListeners.forEach(NeoForge.EVENT_BUS::unregister)
        registeredGameListeners.clear()
    }

    @SubscribeEvent
    fun onServerTick(event: ServerTickEvent.Post) {
        if (event.server !== server) return
        val current = state as? GameServerState.InGame
        if (current != null && ActiveModeGuard.usesWorldProtection()) boundary.tick(current)
        else if (boundary.hasWarnings()) boundary.clear()
        if (current == null) return
        matchReplay.tick()
        when (current.game.modeId) {
            GameModeIds.TRIGGER -> {
                val session = checkNotNull(trigger)
                val wasPreparing = session.preparing
                val result = session.tick(current)
                when {
                    result != null -> finishTrigger(session, result)
                    wasPreparing && !session.preparing -> turnState(session.snapshot())
                    server.tickCount % session.checkpointInterval == 0 -> saveTrigger(session)
                }
            }
            GameModeIds.CTF -> ctfRuntime.supplyFlagStand(current)
            GameModeIds.EXTRACTION -> {
                val result = extractionRuntime.tick(current)
                result.nextState?.let(::turnState)
                if (result.finishMatch) finishGame(null)
            }
        }
    }

    private fun saveTrigger(session: TriggerMatch, flush: Boolean = false) {
        session.publishPresence()
        val snapshot = session.snapshot()
        state = snapshot
        runCatching { if (flush) network.storeState(snapshot) else network.checkpoint(snapshot) }
            .onFailure { logger.error("Could not checkpoint trigger match", it) }
    }

    @SubscribeEvent
    fun onJoin(event: PlayerEvent.PlayerLoggedInEvent) {
        val player = event.entity as? ServerPlayer ?: return
        if (player.server === server) trigger?.join(player)
    }

    @SubscribeEvent
    fun onLeave(event: PlayerEvent.PlayerLoggedOutEvent) {
        val player = event.entity as? ServerPlayer ?: return
        if (player.server === server) trigger?.let {
            it.leave(player)
            it.publishPresence()
        }
    }

    @SubscribeEvent
    fun onRespawnPosition(event: PlayerRespawnPositionEvent) {
        val player = event.entity as? ServerPlayer ?: return
        if (player.server !== server || event.isFromEndFight || player.isSpectator) return
        val game = getOngoingGameOrNull() ?: return
        // Resolve the current side at respawn, including a manual transfer while dead.
        // PlayerRespawnEvent fires after vanilla has sent its position packet.
        val spawn = when (game.modeId) {
            GameModeIds.TRIGGER -> trigger?.respawnTarget(player)
            GameModeIds.CTF -> ctfRuntime.respawnTarget(player, game)
            else -> null
        } ?: return
        event.dimensionTransition = spawn.transition(event.dimensionTransition)
    }

    @SubscribeEvent
    fun onRespawn(event: PlayerEvent.PlayerRespawnEvent) {
        val player = event.entity as? ServerPlayer ?: return
        if (player.server !== server) return
        val mode = getOngoingGameOrNull()?.modeId ?: return
        if (mode != GameModeIds.TRIGGER && mode != GameModeIds.CTF) return
        if (!event.isEndConquered && !player.isSpectator) {
            // Vanilla moved the connection to the spawn, but firstGood* may still refer to the
            // death site until the next network tick. Sync that baseline without another packet.
            player.connection.resetPosition()
        }
        trigger?.afterRespawn(player)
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
            GameModeIds.TRIGGER -> trigger?.join(player)
            GameModeIds.CTF -> ctfRuntime.prepareExistingPlayer(player, current.game)
            GameModeIds.EXTRACTION -> extractionRuntime.prepareExistingPlayer(player, current.game)
        }
    }

    fun finishGame(wonTeam: SvoTeam?) {
        val session = trigger
        if (session != null) finishTrigger(session, session.cancelled())
        else {
            val current = state as? GameServerState.InGame
            if (current != null && current.game.result == null) {
                state = current.withGame(current.game.copy(result = MatchResult(wonTeam?.name?.lowercase(), emptyMap(), "finished")))
            }
            matchCompletion.finish(wonTeam)
        }
    }

    private fun finishTrigger(session: TriggerMatch, result: MatchResult) {
        if (trigger !== session) return
        state = session.snapshot(result)
        session.publishPresence()
        logger.info("[trigger] finished {}", result)
        matchCompletion.finish(null)
    }

    private fun announceMatchOutcome(game: OngoingGame, wonTeam: SvoTeam?) {
        if (game.modeId == GameModeIds.CTF && game.result?.reason != "cancelled") {
            ctfRuntime.announceOutcome(wonTeam)
            return
        }
        game.result?.let { result ->
            val summary = when {
                result.reason == "cancelled" -> "Матч отменён"
                result.winnerId == null -> "Ничья"
                else -> "Победили ${TriggerSides.names[result.winnerId]}"
            }
            val scores = result.scores.entries.joinToString("   ") { (id, score) -> "${TriggerSides.names[id]} $score" }
            notification.showTitle(Component.literal(summary), Component.literal(scores))
            notification.sendGenericMessage(if (scores.isEmpty()) summary else "$summary · $scores")
            return
        }
        notification.sendGenericMessage(if (wonTeam == null) "Game ended in a draw" else "Game ended")
    }

    fun getOngoingGameOrNull(): OngoingGame? = (state as? GameServerState.InGame)?.game

    fun teleportPlayerToSpawn(player: ServerPlayer) {
        val game = getOngoingGameOrNull() ?: return
        if (game.modeId == GameModeIds.TRIGGER) trigger?.teleportToSpawn(player)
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
