package ru.lavafrai.svogame.gameMod.server

import com.mojang.logging.LogUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerBossEvent
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.BossEvent
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.event.TickEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.registries.ForgeRegistries
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.gameMod.api.events.FlagStandUpdatedEvent
import ru.lavafrai.svogame.gameMod.api.events.GameEndedEvent
import ru.lavafrai.svogame.gameMod.api.events.GamePhaseChangedEvent
import ru.lavafrai.svogame.gameMod.api.events.GameResumedEvent
import ru.lavafrai.svogame.gameMod.api.events.GameStartedEvent
import ru.lavafrai.svogame.gameMod.mc.entity.FlagUtils
import org.koin.core.context.startKoin
import ru.lavafrai.svogame.gameMod.NotificationManager
import ru.lavafrai.svogame.gameMod.SvoGameMod
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import ru.lavafrai.svogame.gameMod.data.ExtractionDeathCardState
import ru.lavafrai.svogame.gameMod.data.ExtractionDeathCardStatus
import ru.lavafrai.svogame.gameMod.data.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.data.ExtractionPlayerStatus
import ru.lavafrai.svogame.gameMod.data.ExtractionPhase
import ru.lavafrai.svogame.gameMod.data.GameConstants
import ru.lavafrai.svogame.gameMod.data.GamePhase
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.data.TeamManager
import ru.lavafrai.svogame.gameMod.di.gameModule
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionPoiBlock
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionPoiBlockEntity
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.extraction.definition.ExtractionPoiDefinition
import ru.lavafrai.svogame.gameMod.extraction.definition.ExtractionBlockPos
import ru.lavafrai.svogame.gameMod.extraction.definition.ExtractionMapDefinitionService
import ru.lavafrai.svogame.gameMod.extraction.kit.ExtractionKitService
import ru.lavafrai.svogame.gameMod.mc.entity.FlagEntity
import ru.lavafrai.svogame.gameMod.network.EventServerCommand
import ru.lavafrai.svogame.gameMod.restarter.ServerRestarter
import ru.lavafrai.svogame.gameMod.startup.StartupConnector
import ru.lavafrai.svogame.gameMod.util.randomOne
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.toPlayerId
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import kotlinx.datetime.Clock
import net.minecraft.world.level.GameType
import ru.lavafrai.svogame.gameMod.listeners.OvertimeGameListener
import ru.lavafrai.svogame.gameMod.listeners.SafezoneListener
import ru.lavafrai.svogame.gameMod.listeners.ServerGameListener
import ru.lavafrai.svogame.gameMod.listeners.TeamListener
import ru.lavafrai.svogame.gameMod.mode.ActiveModeGuard
import ru.lavafrai.svogame.gameMod.mode.EventServerCapabilitiesPublisher
import ru.lavafrai.svogame.gameMod.mode.GameModeRegistry
import ru.lavafrai.svogame.gameMod.network.CtfBoundaryStatePacket
import ru.lavafrai.svogame.gameMod.network.NetworkConnector
import ru.lavafrai.svogame.gameMod.network.SvoGameNetwork
import ru.lavafrai.svogame.gameMod.util.toCoordinates
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.EventServerPurpose
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import ru.lavafrai.svogame.shared.models.match.MatchRoster
import ru.lavafrai.svogame.shared.models.match.MatchSide
import ru.lavafrai.svogame.shared.models.AABB as MapAABB
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.MapItem
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.milliseconds

class GameController(
    mod: SvoGameMod,
    val server: MinecraftServer,
): KoinComponent {
    private val logger = LogUtils.getLogger()
    private val scope = mod.gameModScope
    private val restarter by inject<ServerRestarter>()
    private val startup by inject<StartupConnector>()
    private val network by inject<NetworkConnector>()
    private val capabilitiesPublisher by inject<EventServerCapabilitiesPublisher>()
    private val config by inject<ServerConfig>()
    lateinit var state: GameServerState
    val teams = TeamManager(server)
    val notification by inject<NotificationManager>()

    private var phaseJob: Job? = null
    private var endJob: Job? = null
    private var overtimeJob: Job? = null
    // Храним ссылки на BossBar, чтобы избежать наложения при переключении фаз
    private var prepBoss: ServerBossEvent? = null
    private var gameBoss: ServerBossEvent? = null
    private var overtimeBoss: ServerBossEvent? = null
    private var extractionEvacBoss: ServerBossEvent? = null
    private var extractionTickCounter: Int = 0
    private val extractionChannels = ConcurrentHashMap<String, ExtractionChannel>()
    private val lastEvacStatus = ConcurrentHashMap<UUID, Boolean>()
    private val extractionSpectatorTargets = ConcurrentHashMap<UUID, UUID>()
    private val ctfBoundaryWarnings = ConcurrentHashMap<UUID, CtfBoundaryWarning>()

    // SafezoneListener для защиты безопасных зон
    private lateinit var safezoneListener: SafezoneListener

    private enum class ExtractionChannelAction {
        REVIVE,
        BOUNTY,
    }

    private data class ExtractionChannel(
        val id: String,
        val action: ExtractionChannelAction,
        val poiId: String,
        val deathId: String,
        val actorUuid: UUID,
        val actorSquadId: String,
        val ownerUuid: UUID?,
        val startedAtEpochMillis: Long,
        val endsAtEpochMillis: Long,
        val radius: Double,
        val levelKey: ResourceKey<Level>,
        val x: Double,
        val y: Double,
        val z: Double,
        val insertedTag: ItemStack,
        val boss: ServerBossEvent,
    )

    private data class CtfBoundaryWarning(
        val startedAtEpochMillis: Long,
    )

    fun isStateInitialized(): Boolean {
        return this::state.isInitialized
    }

    fun isCtfActive(): Boolean = ActiveModeGuard.isCtfActive()
    fun isExtractionActive(): Boolean = ActiveModeGuard.isExtractionActive()

    fun isSingleplayerDevelopment(): Boolean = !server.isDedicatedServer && config.singleplayerDevelopment

    fun startLocalExtractionEdit(player: ServerPlayer, mapId: String): Result<Unit> {
        if (!isSingleplayerDevelopment()) {
            return Result.failure(IllegalStateException("Singleplayer development is disabled in svo_game_config.json"))
        }
        if (player.serverLevel().dimension() != Level.OVERWORLD) {
            return Result.failure(IllegalStateException("Local SVOEX maps must be started from the overworld"))
        }

        when (val current = state) {
            is GameServerState.Idle -> Unit
            is GameServerState.EditingMap -> {
                if (current.map.id == mapId) return Result.success(Unit)
                return Result.failure(IllegalStateException("Already editing map '${current.map.id}'"))
            }
            else -> return Result.failure(IllegalStateException("Stop the current SVOEX session before starting edit mode"))
        }

        startup.setLocalMapInfo(createLocalMapInfo(player, mapId))
        turnState(
            GameServerState.EditingMap(
                map = MapId(mapId),
                modeId = GameModeIds.EXTRACTION,
                editSessionId = UUID.randomUUID(),
            )
        )
        logger.info("[SVOEX] Local edit session started mapId=$mapId player=${player.uuid}")
        return Result.success(Unit)
    }

    fun startLocalExtractionMatch(player: ServerPlayer, mapId: String): Result<Unit> {
        if (!isSingleplayerDevelopment()) {
            return Result.failure(IllegalStateException("Singleplayer development is disabled in svo_game_config.json"))
        }
        if (player.serverLevel().dimension() != Level.OVERWORLD) {
            return Result.failure(IllegalStateException("Local SVOEX maps must be started from the overworld"))
        }

        val mapInfo = when (val current = state) {
            is GameServerState.Idle -> createLocalMapInfo(player, mapId).also(startup::setLocalMapInfo)
            is GameServerState.EditingMap -> {
                if (current.map.id != mapId) {
                    return Result.failure(IllegalStateException("Currently editing '${current.map.id}', not '$mapId'"))
                }
                startup.loadMapInfo() as? MapInfoResult.Success
                    ?: return Result.failure(IllegalStateException("Local map information is unavailable"))
            }
            else -> return Result.failure(IllegalStateException("Stop the current SVOEX session before starting a match"))
        }

        if (state is GameServerState.EditingMap) {
            val definition = ExtractionMapDefinitionService.buildDefinition(
                mapId = mapId,
                mapInfo = mapInfo,
                pois = ExtractionMapDefinitionService.snapshotLoadedPois(),
            )
            ExtractionMapDefinitionService.exportDefinition(definition)
            turnState(GameServerState.Idle)
        }

        val playerId = player.uuid.toPlayerId()
        val roster = MatchRoster(
            sides = listOf(
                MatchSide(
                    id = "local",
                    displayName = player.name.string,
                    squadId = "local",
                    players = listOf(playerId),
                )
            )
        )
        val matchId = UUID.randomUUID()
        val bootSpec = MatchBootSpec(
            matchId = matchId,
            modeId = GameModeIds.EXTRACTION,
            mapId = MapId(mapId),
            roster = roster,
        )
        onPrepareGame(
            PrepareGameRequest(
                gameId = matchId,
                modeId = GameModeIds.EXTRACTION,
                players = listOf(playerId),
                attackTeam = emptyList(),
                defenseTeam = emptyList(),
                spectatorTeam = emptyList(),
                matchBootSpec = bootSpec,
            )
        )
        if (state !is GameServerState.InGame || !isExtractionActive()) {
            return Result.failure(IllegalStateException("Local extraction match could not be prepared"))
        }

        preparePlayer(player)
        teleportPlayerToSpawn(player)
        logger.info("[SVOEX] Local match started mapId=$mapId matchId=$matchId player=${player.uuid}")
        return Result.success(Unit)
    }

    fun stopLocalExtractionSession(): Result<Unit> {
        if (!isSingleplayerDevelopment()) {
            return Result.failure(IllegalStateException("Singleplayer development is disabled in svo_game_config.json"))
        }
        if (state is GameServerState.Idle) return Result.success(Unit)
        turnState(GameServerState.Idle)
        logger.info("[SVOEX] Local session stopped")
        return Result.success(Unit)
    }

    fun giveLocalOperationMap(player: ServerPlayer): Result<Int> {
        if (!isSingleplayerDevelopment()) {
            return Result.failure(IllegalStateException("Local operation maps are only available in singleplayer development"))
        }
        val extraction = (state as? GameServerState.InGame)?.extractionState
            ?: return Result.failure(IllegalStateException("Start a local SVOEX match first"))
        val knownPois = extraction.mapDefinition?.pois?.map { it.id }?.toSet() ?: emptySet()
        val squadId = findExtractionSquadId(player.uuid, extraction)
        giveMandatoryItem(player, createOperationMapStack(player, squadId, knownPois, extraction))
        return Result.success(knownPois.size)
    }

    /** Keeps a locally-authored POI live for the current match and refreshes the operation map. */
    fun onRuntimeExtractionPoiPlaced(blockEntity: ExtractionPoiBlockEntity) {
        if (!isSingleplayerDevelopment()) return
        val current = state as? GameServerState.InGame ?: return
        val extraction = current.extractionState ?: return
        val level = blockEntity.level as? ServerLevel ?: return
        if (level.server !== server) return

        val definition = extraction.mapDefinition ?: return
        val poi = ExtractionPoiDefinition(
            id = blockEntity.poiId,
            type = blockEntity.poiType,
            pos = ExtractionBlockPos(
                x = blockEntity.blockPos.x.toLong(),
                y = blockEntity.blockPos.y.toLong(),
                z = blockEntity.blockPos.z.toLong(),
            ),
            dimension = level.dimension().location().toString(),
            facing = "north",
            preset = blockEntity.preset,
            settings = runCatching { Json.parseToJsonElement(blockEntity.settingsJson).jsonObject }
                .getOrDefault(JsonObject(emptyMap())),
        )
        if (definition.bounds?.contains(poi.pos) == false) {
            logger.warn("[SVOEX] Local runtime POI ignored outside map bounds poiId=${poi.id}")
            return
        }

        updateExtractionState { currentExtraction ->
            val currentDefinition = currentExtraction.mapDefinition ?: return@updateExtractionState currentExtraction
            val updatedDefinition = currentDefinition.copy(
                pois = (currentDefinition.pois.filterNot { it.id == poi.id } + poi)
                    .sortedWith(compareBy<ExtractionPoiDefinition> { it.type }.thenBy { it.id }),
            )
            val updatedKnowledge = currentExtraction.roster.sides.associate { side ->
                val squadId = side.squadId ?: side.id
                squadId to ((currentExtraction.squadKnowledge[squadId] ?: emptySet()) + poi.id)
            }
            currentExtraction.copy(mapDefinition = updatedDefinition, squadKnowledge = updatedKnowledge)
        }
        val updated = (state as? GameServerState.InGame)?.extractionState ?: return
        refreshOperationMapsForAllSquads(updated)
        logger.info("[SVOEX] Local runtime POI registered poiId=${poi.id} type=${poi.type}")
    }

    private fun createLocalMapInfo(player: ServerPlayer, mapId: String): MapInfoResult.Success {
        val pos = player.blockPosition()
        val dimension = player.serverLevel().dimension().location().toString()
        val radius = LOCAL_MAP_RADIUS
        val coordinates = Coordinates(dimension, pos.x.toLong(), pos.y.toLong(), pos.z.toLong())
        return MapInfoResult.Success(
            mapId = mapId,
            archivePath = "singleplayer",
            extractPath = "singleplayer",
            attackRespawn = coordinates,
            defenseRespawn = coordinates,
            attackRespawnZone = MapAABB(dimension, coordinates.x - 8, coordinates.y - 4, coordinates.z - 8, coordinates.x + 8, coordinates.y + 4, coordinates.z + 8),
            bounds = MapAABB(dimension, coordinates.x - radius, -64, coordinates.z - radius, coordinates.x + radius, 320, coordinates.z + radius),
        )
    }

    init {
        instance = this

        startKoin {
            modules(gameModule(this@GameController, server))
        }

        logger.info("[${SvoGameMod.MOD_ID}] GameController initialized")
        ExtractionKitService.configure(config.extraction.kitsPath)
        MinecraftForge.EVENT_BUS.register(this)
        logger.info("[SVOEX] Listener registered: GameController")
        MinecraftForge.EVENT_BUS.register(ServerGameListener(this))
        logger.info("[SVOEX] Listener registered: ServerGameListener")
        MinecraftForge.EVENT_BUS.register(OvertimeGameListener(this))
        logger.info("[SVOEX] Listener registered: OvertimeGameListener")
        MinecraftForge.EVENT_BUS.register(TeamListener(this))
        logger.info("[SVOEX] Listener registered: TeamListener")
        
        try {
            safezoneListener = SafezoneListener(this)
            MinecraftForge.EVENT_BUS.register(safezoneListener)
            logger.info("[SVOEX] Listener registered: SafezoneListener")
            logger.info("[${SvoGameMod.MOD_ID}] SafezoneListener registered successfully")
        } catch (e: Exception) {
            logger.error("[${SvoGameMod.MOD_ID}] Failed to register SafezoneListener", e)
        }

        scope.launch {
            val redisConnector by inject<NetworkConnector>()
            redisConnector.events.consumeEach { event ->
                when (event) {
                    is EventServerCommand.WipeRequest -> { onWipeRequest(event.request) }
                    is EventServerCommand.PrepareGame -> { onPrepareGame(event.request) }
                    is EventServerCommand.AddPlayer -> { onAddPlayer(event.request) }
                    is EventServerCommand.EditStop -> { onEditStop(event.request) }
                }
            }
        }

        onServerStarting()
    }

    fun onServerStarting() {
        logger.info("Server starting event received")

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
        val ongoingGame = OngoingGame(
            gameId = request.gameId,
            modeId = request.modeId,
            startTime = now,
            players = request.players,
            attackTeam = request.attackTeam,
            defenseTeam = request.defenseTeam,
            spectatorTeam = request.spectatorTeam,
            expectedEnd = now + GameConstants.TOTAL_GAME_DURATION,
            expectedPreparationsEnd = now + GameConstants.PREPARATIONS_PHASE_DURATION,
            mapInfo = mapInfo,
            matchBootSpec = request.matchBootSpec,
        )
        network.respondGamePrepared(success = true, message = null, ongoingGame = ongoingGame)
        prepareWorld()
        // Start the game in Preparation phase by default
        turnState(GameServerState.InGame(ongoingGame, GamePhase.Preparation))
    }

    private fun prepareExtractionGame(
        request: PrepareGameRequest,
        now: kotlinx.datetime.Instant,
        mapInfo: MapInfoResult.Success,
    ) {
        val bootSpec = request.matchBootSpec ?: startup.loadBootSpec()
        if (bootSpec == null) {
            logger.warn("[SVOEX] Cannot prepare extraction match without MatchBootSpec")
            network.respondGamePrepared(success = false, message = "Extraction MatchBootSpec is missing", ongoingGame = null)
            return
        }
        val roster = bootSpec.roster
        val players = (roster.sides.flatMap { it.players } + roster.spectators).distinctBy { it.uuid }
        val mapDefinition = ExtractionMapDefinitionService.loadOrCreateTemplateDefinition(bootSpec.mapId.id, mapInfo)
            .onSuccess { definition ->
                val report = ExtractionMapDefinitionService.validateDefinition(definition)
                logger.info(
                    "[SVOEX] Generated map definition loaded mapId=${definition.mapId} pois=${definition.pois.size} errors=${report.errors} warnings=${report.warnings}"
                )
            }
            .onFailure { error ->
                logger.warn("[SVOEX] Generated map definition not loaded mapId=${bootSpec.mapId.id} reason=${error.message}")
            }
            .getOrNull()
        val extractionState = ExtractionMatchState(
            phase = ExtractionPhase.WARMUP,
            phaseEndsAtEpochMillis = now.toEpochMilliseconds(),
            roster = roster,
            mapDefinition = mapDefinition,
            matchSeed = bootSpec.matchId.mostSignificantBits xor bootSpec.matchId.leastSignificantBits,
            playerStatuses = players.associate { it.uuid.toString() to ExtractionPlayerStatus.ALIVE },
            score = roster.sides.associate { (it.squadId ?: it.id) to 0 },
        )
        logger.info("[SVOEX] Match prepare started matchId=${bootSpec.matchId} mapId=${bootSpec.mapId.id} squads=${roster.sides.size}")

        val ongoingGame = OngoingGame(
            gameId = bootSpec.matchId,
            modeId = GameModeIds.EXTRACTION,
            startTime = now,
            players = players,
            attackTeam = emptyList(),
            defenseTeam = emptyList(),
            spectatorTeam = roster.spectators,
            expectedEnd = now + extractionTotalDurationSeconds().seconds,
            expectedPreparationsEnd = now,
            mapInfo = mapInfo,
            matchBootSpec = bootSpec,
        )

        network.respondGamePrepared(success = true, message = null, ongoingGame = ongoingGame)
        prepareExtractionWorld(extractionState)
        logger.info("[SVOEX] Match state created phase=${extractionState.phase}")
        turnState(
            GameServerState.InGame(
                game = ongoingGame,
                phase = GamePhase.Preparation,
                extractionState = extractionState,
            )
        )
    }

    fun onAddPlayer(request: AddPlayerRequest) {
        logger.info("Received add player request: $request")
        val currentState = state
        if (currentState !is GameServerState.InGame) {
            logger.warn("Cannot add player while not in InGame state, current state: $currentState")
            network.respondAddPlayer(success = false, message = "Server is not in InGame state")
            return
        }

        val game = currentState.game
        val playerId = request.player
        val team = request.team

        // Check if player is already in the game
        if (game.players.any { it.uuid == playerId.uuid }) {
            logger.warn("Player ${playerId.uuid} is already in the game")
            network.respondAddPlayer(success = false, message = "Player is already in the game")
            return
        }

        // Add player to the appropriate team list
        val updatedGame = when (team) {
            SvoTeam.Attack -> game.copy(
                players = game.players + playerId,
                attackTeam = game.attackTeam + playerId
            )
            SvoTeam.Defense -> game.copy(
                players = game.players + playerId,
                defenseTeam = game.defenseTeam + playerId
            )
            SvoTeam.Spectators -> game.copy(
                players = game.players + playerId,
                spectatorTeam = game.spectatorTeam + playerId
            )
        }

        // Update state with the new game — must go through turnState() to keep timers alive.
        // Direct assignment would create a new game object reference, breaking all coroutine
        // loop guards that check `st.game == game` (data class structural equality).
        val updatedState = currentState.copy(game = updatedGame)
        turnState(updatedState)

        // Always assign the scoreboard team by name — works even before the player joins,
        // so all listeners that check team membership see the correct team on first join event.
        teams.addPlayerToTeamByName(request.playerName, team)
        logger.info("Player ${request.playerName} pre-assigned to scoreboard team ${team.name}")

        // If player is already online, fully prepare and teleport them
        val player = server.playerList.getPlayer(playerId.uuid)
        if (player != null) {
            preparePlayer(player)
            teleportPlayerToSpawn(player)
            logger.info("Player ${player.name.string} prepared and teleported to spawn for team ${team.name}")
        } else {
            logger.info("Player ${request.playerName} added to game but is not online yet — team pre-assigned, will be prepared on join")
        }

        network.respondAddPlayer(success = true, message = null)
        logger.info("Player ${playerId.uuid} successfully added to team ${team.name}")
    }

    fun beginGameOrTechnicalDefeat(game: OngoingGame) {
        val st = state as? GameServerState.InGame
        val stand = st?.defenseFlagStand
        if (stand == null) {
            logger.warn("Defense flag stand is not placed by game start — awarding technical victory to Attack.")
            finishGame(SvoTeam.Attack)
            return
        }

        val now = Clock.System.now()
        val adjustedGame = if (now < game.expectedPreparationsEnd) {
            val newExpectedEnd = now + GameConstants.GAME_PHASE_DURATION
            logger.info("Preparation ended early. Adjusting game end time from ${game.expectedEnd} to $newExpectedEnd")
            game.copy(expectedEnd = newExpectedEnd)
        } else {
            game
        }

        turnState(GameServerState.InGame(adjustedGame, GamePhase.Game, stand))
        teleportAttackPlayersIfTooFar(adjustedGame)
        notification.notifyGameEndTime(adjustedGame.expectedEnd)
        notification.notifyGameStarted()
    }

    private fun turnState(nextState: GameServerState) {
        val state = hydrateExtractionState(nextState)
        val oldState = this.state
        logger.info("Transitioning to state: $state")
        ActiveModeGuard.setFromState(state)

        // Event Firing Logic
        if (oldState !is GameServerState.InGame && state is GameServerState.InGame) {
             // Started a new game
             MinecraftForge.EVENT_BUS.post(GameStartedEvent(state.game))
        }

        if (oldState is GameServerState.InGame && state is GameServerState.InGame) {
            if (oldState.phase != state.phase) {
                MinecraftForge.EVENT_BUS.post(GamePhaseChangedEvent(state.game, oldState.phase, state.phase))
            }
        }

        this.state = state
        if (state is GameServerState.Idle) {
            network.clearState()
            teams.clearAllSvoTeams()
        } else network.storeState(state)
        capabilitiesPublisher.publish(state)

        cancelTimers()
        scheduleJobsForCurrentState()
        if (state !is GameServerState.InGame || state.game.modeId != GameModeIds.CTF) {
            clearCtfBoundaryWarnings()
        }

        // Если вошли в фазу Game — спавним флаг на стенде (если он задан и флаг ещё не в мире)
        if (state is GameServerState.InGame && state.game.modeId == GameModeIds.CTF && state.phase == GamePhase.Game) {
            spawnFlagAtDefenseStandIfAvailable()
        }
    }

    private fun hydrateExtractionState(state: GameServerState): GameServerState {
        if (state !is GameServerState.InGame || state.game.modeId != GameModeIds.EXTRACTION) return state
        val extraction = state.extractionState ?: return state
        if (extraction.mapDefinition != null) return state

        val mapInfo = state.game.mapInfo
        val mapId = state.game.matchBootSpec?.mapId?.id ?: mapInfo.mapId
        val definition = ExtractionMapDefinitionService.loadOrCreateTemplateDefinition(mapId, mapInfo)
            .onSuccess { loaded ->
                val report = ExtractionMapDefinitionService.validateDefinition(loaded)
                logger.info(
                    "[SVOEX] Hydrated extraction map definition mapId=${loaded.mapId} pois=${loaded.pois.size} errors=${report.errors} warnings=${report.warnings}"
                )
            }
            .onFailure { error ->
                logger.warn("[SVOEX] Extraction map definition hydration failed mapId=$mapId reason=${error.message}")
            }
            .getOrNull()
            ?: return state

        val initiallyKnownPois = definition.pois
            .filter { poi -> poi.type != ExtractionPoiType.LOOT_CONTAINER.id }
            .map { poi -> poi.id }
            .toSet()
        val repairedKnowledge = extraction.roster.sides.fold(extraction.squadKnowledge) { knowledge, side ->
            val squadId = side.squadId ?: side.id
            knowledge + (squadId to ((knowledge[squadId] ?: emptySet()) + initiallyKnownPois))
        }
        val extractionZoneIds = definition.pois
            .filter { poi -> poi.type == ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE || poi.type == ExtractionPoiType.EXTRACTION_ZONE_MARKER.id }
            .sortedBy { poi -> poi.id }
            .map { poi -> poi.id }
        val expectedZones = when {
            extraction.expectedExtractionZones.isNotEmpty() -> extraction.expectedExtractionZones
            extraction.phase == ExtractionPhase.ESCALATION || extraction.phase == ExtractionPhase.EVACUATION -> extractionZoneIds.take(5)
            else -> extraction.expectedExtractionZones
        }
        val activeZones = when {
            extraction.activeExtractionZones.isNotEmpty() -> extraction.activeExtractionZones
            extraction.phase == ExtractionPhase.EVACUATION -> expectedZones.sorted().take(3)
            else -> extraction.activeExtractionZones
        }

        return state.copy(
            extractionState = extraction.copy(
                mapDefinition = definition,
                squadKnowledge = repairedKnowledge,
                expectedExtractionZones = expectedZones,
                activeExtractionZones = activeZones,
            )
        )
    }

    private fun scheduleJobsForCurrentState() {
        val current = state
        if (current !is GameServerState.InGame) return
        if (current.game.modeId == GameModeIds.EXTRACTION) {
            scheduleExtractionJobs(current)
            return
        }
        if (current.game.modeId != GameModeIds.CTF) return

        val now = Clock.System.now()
        val game = current.game

        // Phase switch handling
        if (now >= game.expectedPreparationsEnd && current.phase != GamePhase.Game && current.phase != GamePhase.Overtime) {
            logger.info("Preparation phase is over. Switching to Game phase.")
            beginGameOrTechnicalDefeat(game)
            return
        }
        if (current.phase == GamePhase.Preparation) {
            val untilPrepEnd: Duration = game.expectedPreparationsEnd - now
            if (untilPrepEnd.isPositive()) {
                logger.info("Scheduling preparation phase end in $untilPrepEnd (with BossBar countdown)")
                phaseJob = scope.launch {
                    showPreparationCountdownBossBar(game, untilPrepEnd)
                    val st = state
                    if (st is GameServerState.InGame && st.game == game && st.phase == GamePhase.Preparation) {
                        logger.info("Preparation phase ended by timer. Switching to Game phase.")
                        beginGameOrTechnicalDefeat(game)
                    }
                }
            } else {
                // overdue, switch immediately
                beginGameOrTechnicalDefeat(game)
                return
            }
        }

        // Auto-finish handling — планируем таймер только если мы уже в основной фазе Game.
        if (current.phase == GamePhase.Game) {
            val untilEnd: Duration = game.expectedEnd - now
            if (untilEnd.isPositive()) {
                logger.info("Scheduling game end in $untilEnd (phase=Game)")
                endJob = scope.launch {
                    phaseJob?.join()
                    delay(300.milliseconds)
                    phaseJob?.join()

                    // НОВОЕ: ждём до момента, когда останется 30 минут
                    val remaining = game.expectedEnd - Clock.System.now()
                    if (remaining > 30.minutes) {
                        val waitTime = remaining - 30.minutes
                        logger.info("Waiting $waitTime before showing game BossBar (30 min threshold)")
                        delay(waitTime)
                    }

                    // Показываем BossBar только если осталось 30 минут или меньше
                    showGameCountdownBossBar(game)

                    val st = state
                    if (st is GameServerState.InGame && st.game == game) {
                        logger.info("Game time exceeded. Checking for overtime conditions.")
                        // Проверяем, держит ли игрок атаки флаг
                        if (isFlagCarriedByAttackTeam()) {
                            logger.info("Attack team carrier has flag. Starting overtime.")
                            startOvertime(game)
                        } else {
                            logger.info("Attack team does not have flag. Defense wins by timeout.")
                            finishGame(SvoTeam.Defense)
                            notification.notifyDefenseWinByTimeout()
                        }
                    }
                }
            } else {
                logger.info("Game end time already exceeded at startup. Auto-finishing with Defense victory immediately.")
                finishGame(SvoTeam.Defense)
                notification.notifyDefenseWinByTimeout()
            }
        }

        // Overtime phase handling
        if (current.phase == GamePhase.Overtime && current.overtimeStartTime != null) {
            logger.info("Scheduling overtime monitoring (indefinite until flag is delivered or not picked up)")
            overtimeJob = scope.launch {
                while (true) {
                    val st = state
                    if (st !is GameServerState.InGame || st.game != game || st.phase != GamePhase.Overtime) break

                    // Проверяем, держит ли атака флаг
                    val attackHasFlag = isFlagCarriedByAttackTeam()

                    if (!attackHasFlag) {
                        // Флаг больше не в руках атаки - проверяем, был ли он доставлен или упал
                        val stFinal = state
                        if (stFinal is GameServerState.InGame && stFinal.phase == GamePhase.Overtime) {
                            logger.info("Flag no longer with attack team during overtime.")
                            // Если флаг был сброшен и таймер запущен, он будет в flagDroppedTime
                            // Если флаг был доставлен, уже будет вызван onFlagDelivered()
                            // Если просто потеряли флаг - это ошибка, но защита побеждает
                            if (stFinal.flagDroppedTime == null) {
                                // Флаг потерян, не был сброшен - защита побеждает
                                logger.info("Flag lost without being dropped. Defense wins.")
                                finishGame(SvoTeam.Defense)
                            }
                        }
                        break
                    }

                    delay(1.seconds)
                }
            }
        }
    }

    private fun cancelTimers() {
        logger.info("Cancelling existing phase and end timers")
        phaseJob?.cancel()
        phaseJob = null
        endJob?.cancel()
        endJob = null
        overtimeJob?.cancel()
        overtimeJob = null
    }

    @SubscribeEvent
    fun onServerTick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        if (isCtfActive()) {
            tickCtfBoundaryWarnings()
        } else if (ctfBoundaryWarnings.isNotEmpty()) {
            clearCtfBoundaryWarnings()
        }

        if (!isExtractionActive()) return
        val current = state as? GameServerState.InGame ?: return
        val extraction = current.extractionState ?: return

        extractionTickCounter++
        tickExtractionChannels()
        tickExtractionSpectatorLocks(current, extraction)
        if (extractionTickCounter % config.extraction.evacuationBossbarUpdateTicks.coerceAtLeast(1) == 0) {
            tickExtractionEvacuationUi(current, extraction)
        }
    }

    private fun tickCtfBoundaryWarnings() {
        val current = state as? GameServerState.InGame ?: return
        if (current.game.modeId != GameModeIds.CTF) return

        val zones = listOf(current.game.mapInfo.bounds)

        val timeoutMillis = (config.ctf.outOfBoundsSeconds.coerceAtLeast(1L) * 1000L)
        val now = Clock.System.now().toEpochMilliseconds()
        val onlineUuids = server.playerList.players.map { player -> player.uuid }.toSet()

        for (player in server.playerList.players) {
            if (!shouldCheckCtfBoundary(player, current)) {
                clearCtfBoundaryWarning(player, timeoutMillis)
                continue
            }

            if (isInsideAnyBoundaryZone(player, zones)) {
                clearCtfBoundaryWarning(player, timeoutMillis)
                continue
            }

            val warning = ctfBoundaryWarnings[player.uuid] ?: CtfBoundaryWarning(now).also { started ->
                ctfBoundaryWarnings[player.uuid] = started
                logger.info("[SVO][ctf] Player left map bounds player=${player.name.string} uuid=${player.uuid}")
            }
            val elapsedMillis = (now - warning.startedAtEpochMillis).coerceAtLeast(0L)
            val remainingMillis = (timeoutMillis - elapsedMillis).coerceAtLeast(0L)

            if (remainingMillis <= 0L) {
                ctfBoundaryWarnings.remove(player.uuid)
                SvoGameNetwork.sendToPlayer(player, inactiveCtfBoundaryPacket(timeoutMillis))
                player.displayClientMessage(Component.literal("You died outside the map boundary."), false)
                logger.info("[SVO][ctf] Boundary timeout expired player=${player.name.string} uuid=${player.uuid}")
                player.kill()
                continue
            }

            SvoGameNetwork.sendToPlayer(
                player,
                CtfBoundaryStatePacket(
                    active = true,
                    remainingMillis = remainingMillis,
                    totalMillis = timeoutMillis,
                    outsideElapsedMillis = elapsedMillis,
                )
            )
        }

        ctfBoundaryWarnings.keys
            .filter { uuid -> uuid !in onlineUuids }
            .forEach { uuid -> ctfBoundaryWarnings.remove(uuid) }
    }

    private fun shouldCheckCtfBoundary(player: ServerPlayer, current: GameServerState.InGame): Boolean {
        if (player.isSpectator || player.gameMode.gameModeForPlayer == GameType.SPECTATOR) return false
        if (current.game.players.none { playerId -> playerId.uuid == player.uuid }) return false
        return when (teams.getPlayerTeam(player)) {
            SvoTeam.Attack,
            SvoTeam.Defense -> true
            SvoTeam.Spectators,
            null -> false
        }
    }

    private fun isInsideAnyBoundaryZone(player: ServerPlayer, zones: List<MapAABB>): Boolean {
        val dimension = normalizeMapDimension(player.serverLevel().dimension().location().toString())
        val ignoreY = isRidingSuperbWarfareVehicle(player)
        return zones.any { zone ->
            isInsideBoundaryZone(
                dimension = dimension,
                x = player.x,
                y = player.y,
                z = player.z,
                zone = zone,
                ignoreY = ignoreY,
            )
        }
    }

    private fun isInsideBoundaryZone(
        dimension: String,
        x: Double,
        y: Double,
        z: Double,
        zone: MapAABB,
        ignoreY: Boolean,
    ): Boolean {
        if (normalizeMapDimension(zone.dimension) != dimension) return false
        return x >= zone.minX.toDouble() &&
            x <= zone.maxX.toDouble() + 1.0 &&
            (ignoreY || (y >= zone.minY.toDouble() && y <= zone.maxY.toDouble() + 1.0)) &&
            z >= zone.minZ.toDouble() &&
            z <= zone.maxZ.toDouble() + 1.0
    }

    private fun isRidingSuperbWarfareVehicle(player: ServerPlayer): Boolean {
        if (isSuperbWarfareVehicleChain(player.vehicle)) return true

        val rootVehicle = player.rootVehicle
        return rootVehicle != player && isSuperbWarfareVehicleChain(rootVehicle)
    }

    private fun isSuperbWarfareVehicleChain(start: Entity?): Boolean {
        var vehicle = start
        val visited = HashSet<UUID>()
        while (vehicle != null && visited.add(vehicle.uuid)) {
            if (isSuperbWarfareVehicle(vehicle)) return true
            vehicle = vehicle.vehicle
        }
        return false
    }

    private fun isSuperbWarfareVehicle(entity: Entity): Boolean {
        val key = ForgeRegistries.ENTITY_TYPES.getKey(entity.type)
        val namespace = key?.namespace?.lowercase().orEmpty()
        val path = key?.path?.lowercase().orEmpty()
        val isSuperbWarfareVehicleClass = hasEntityClass(entity) { className ->
            className.startsWith(SUPERB_WARFARE_VEHICLE_PACKAGE)
        }
        val hasVehicleClass = hasEntityClass(entity) { className ->
            className.contains(".entity.vehicle.") ||
                className.endsWith(".vehicleentity") ||
                className.endsWith(".geovehicleentity")
        }
        val hasWarfareClass = hasEntityClass(entity) { className ->
            className.contains("warfare")
        }

        return isSuperbWarfareVehicleClass ||
            (namespace.contains("superbwarfare") && hasVehicleClass) ||
            (path.contains("vehicle") && hasWarfareClass)
    }

    private fun hasEntityClass(entity: Entity, predicate: (String) -> Boolean): Boolean {
        var type: Class<*>? = entity.javaClass
        while (type != null) {
            if (predicate(type.name.lowercase())) return true
            type = type.superclass
        }
        return false
    }

    private fun normalizeMapDimension(dimension: String): String {
        return dimension.removePrefix("minecraft:")
    }

    private fun clearCtfBoundaryWarning(player: ServerPlayer, timeoutMillis: Long) {
        val removed = ctfBoundaryWarnings.remove(player.uuid) ?: return
        SvoGameNetwork.sendToPlayer(player, inactiveCtfBoundaryPacket(timeoutMillis))
        logger.info(
            "[SVO][ctf] Player returned inside map bounds player=${player.name.string} uuid=${player.uuid} outsideMillis=${Clock.System.now().toEpochMilliseconds() - removed.startedAtEpochMillis}"
        )
    }

    private fun clearCtfBoundaryWarnings() {
        if (ctfBoundaryWarnings.isEmpty()) return
        val timeoutMillis = (config.ctf.outOfBoundsSeconds.coerceAtLeast(1L) * 1000L)
        val activeUuids = ctfBoundaryWarnings.keys.toSet()
        for (player in server.playerList.players) {
            if (player.uuid in activeUuids) {
                SvoGameNetwork.sendToPlayer(player, inactiveCtfBoundaryPacket(timeoutMillis))
            }
        }
        ctfBoundaryWarnings.clear()
    }

    private fun inactiveCtfBoundaryPacket(timeoutMillis: Long): CtfBoundaryStatePacket {
        return CtfBoundaryStatePacket(
            active = false,
            remainingMillis = 0L,
            totalMillis = timeoutMillis.coerceAtLeast(1L),
            outsideElapsedMillis = 0L,
        )
    }

    private fun tickExtractionChannels() {
        if (extractionChannels.isEmpty()) return
        val extraction = (state as? GameServerState.InGame)?.extractionState
        val now = Clock.System.now().toEpochMilliseconds()
        extractionChannels.values.toList().forEach { channel ->
            val actor = server.playerList.getPlayer(channel.actorUuid)
            if (channel.action == ExtractionChannelAction.REVIVE && extraction != null && !isReviveAllowedInPhase(extraction.phase)) {
                cancelExtractionChannel(channel, "revive_phase_closed")
                return@forEach
            }
            if (channel.action == ExtractionChannelAction.REVIVE && channel.ownerUuid?.let { server.playerList.getPlayer(it) } == null) {
                cancelExtractionChannel(channel, "revive_target_offline")
                return@forEach
            }
            if (actor?.isShiftKeyDown == true) {
                cancelExtractionChannel(channel, "shift_cancel")
                return@forEach
            }
            if (extractionChannelHoldingPlayers(channel, extraction).isEmpty()) {
                cancelExtractionChannel(channel, "squad_left_radius")
                return@forEach
            }
            if (now >= channel.endsAtEpochMillis) {
                completeExtractionChannel(channel)
                return@forEach
            }

            val total = (channel.endsAtEpochMillis - channel.startedAtEpochMillis).coerceAtLeast(1L)
            val elapsed = (now - channel.startedAtEpochMillis).coerceAtLeast(0L)
            val progress = (elapsed.toDouble() / total.toDouble()).coerceIn(0.0, 1.0).toFloat()
            channel.boss.progress = progress
            channel.boss.name = Component.literal(
                "[SVOEX] ${channel.action.name.lowercase()} ${formatMillis(channel.endsAtEpochMillis - now)}"
            )
            updateExtractionChannelBossPlayers(channel)

            val level = server.getLevel(channel.levelKey)
            if (level != null && extractionTickCounter % 10 == 0) {
                level.sendParticles(
                    ParticleTypes.ENCHANT,
                    channel.x,
                    channel.y + 1.15,
                    channel.z,
                    8,
                    0.35,
                    0.25,
                    0.35,
                    0.02,
                )
            }
            if (level != null && extractionTickCounter % 20 == 0) {
                level.playSound(null, channel.x, channel.y, channel.z, SoundEvents.BEACON_AMBIENT, SoundSource.BLOCKS, 0.35f, 1.6f)
            }
        }
    }

    private fun extractionChannelHoldingPlayers(
        channel: ExtractionChannel,
        extraction: ExtractionMatchState?,
    ): List<ServerPlayer> {
        if (extraction == null) {
            val actor = server.playerList.getPlayer(channel.actorUuid) ?: return emptyList()
            if (actor.level().dimension() != channel.levelKey) return emptyList()
            return if (actor.distanceToSqr(channel.x, channel.y, channel.z) <= channel.radius * channel.radius) {
                listOf(actor)
            } else {
                emptyList()
            }
        }

        val radiusSqr = channel.radius * channel.radius
        return livingOnlinePlayersInSquad(channel.actorSquadId, extraction)
            .filter { player -> player.level().dimension() == channel.levelKey }
            .filter { player -> player.distanceToSqr(channel.x, channel.y, channel.z) <= radiusSqr }
    }

    private fun tickExtractionEvacuationUi(current: GameServerState.InGame, extraction: ExtractionMatchState) {
        if (extraction.phase != ExtractionPhase.EVACUATION) {
            clearExtractionEvacuationUi()
            return
        }

        val boss = extractionEvacBoss ?: ServerBossEvent(
            Component.literal("[SVOEX] Evacuation"),
            BossEvent.BossBarColor.RED,
            BossEvent.BossBarOverlay.PROGRESS,
        ).also { extractionEvacBoss = it }

        boss.removeAllPlayers()
        val onlinePlayers = current.game.players.mapNotNull { server.playerList.getPlayer(it.uuid) }
        val alivePlayers = onlinePlayers.filter {
            (extraction.playerStatuses[it.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE) == ExtractionPlayerStatus.ALIVE
        }
        alivePlayers.forEach { boss.addPlayer(it) }

        val now = Clock.System.now().toEpochMilliseconds()
        val remaining = (extraction.phaseEndsAtEpochMillis - now).coerceAtLeast(0L)
        val total = (config.extraction.evacuationSeconds.coerceAtLeast(1L) * 1000L)
        boss.progress = (remaining.toDouble() / total.toDouble()).coerceIn(0.0, 1.0).toFloat()

        var anyInZone = false
        alivePlayers.forEach { player ->
            val inZone = isPlayerInsideActiveExtractionZone(player, extraction)
            anyInZone = anyInZone || inZone
            val previous = lastEvacStatus.put(player.uuid, inZone)
            if (previous == null || previous != inZone) {
                logger.info("[SVOEX] Player evacuation status changed player=${player.uuid} inZone=$inZone")
            }
            player.displayClientMessage(
                Component.literal(
                    if (inZone) "[SVOEX] Evacuation ready: hold this zone until the timer ends."
                    else "[SVOEX] Evacuation active: reach an active zone."
                ),
                true,
            )
        }

        boss.color = if (anyInZone) BossEvent.BossBarColor.GREEN else BossEvent.BossBarColor.RED
        boss.name = Component.literal("[SVOEX] Evacuation ${formatMillis(remaining)}")

        if (extractionTickCounter % 20 == 0) {
            sendActiveExtractionZoneParticles(extraction)
        }
    }

    private fun sendActiveExtractionZoneParticles(extraction: ExtractionMatchState) {
        val activeZoneIds = extraction.activeExtractionZones.toSet()
        if (activeZoneIds.isEmpty()) return
        val level = server.overworld()
        extraction.mapDefinition
            ?.pois
            ?.filter { it.id in activeZoneIds }
            ?.forEach { poi ->
                level.sendParticles(
                    ParticleTypes.CAMPFIRE_COSY_SMOKE,
                    poi.pos.x.toDouble() + 0.5,
                    poi.pos.y.toDouble() + 1.0,
                    poi.pos.z.toDouble() + 0.5,
                    12,
                    1.5,
                    0.35,
                    1.5,
                    0.01,
                )
                level.sendParticles(
                    ParticleTypes.HAPPY_VILLAGER,
                    poi.pos.x.toDouble() + 0.5,
                    poi.pos.y.toDouble() + 0.2,
                    poi.pos.z.toDouble() + 0.5,
                    8,
                    1.0,
                    0.1,
                    1.0,
                    0.0,
                )
            }
    }

    private fun clearExtractionEvacuationUi() {
        extractionEvacBoss?.removeAllPlayers()
        extractionEvacBoss = null
        lastEvacStatus.clear()
    }

    private fun tickExtractionSpectatorLocks(current: GameServerState.InGame, extraction: ExtractionMatchState) {
        current.game.players
            .mapNotNull { playerId -> server.playerList.getPlayer(playerId.uuid) }
            .forEach { player -> enforceExtractionSpectatorState(player, extraction) }
    }

    private fun enforceExtractionSpectatorState(player: ServerPlayer, extraction: ExtractionMatchState) {
        if (!isExtractionSquadParticipant(player.uuid, extraction)) {
            if (extraction.roster.spectators.any { it.uuid == player.uuid }) {
                player.setGameMode(GameType.SPECTATOR)
            }
            player.removeTag(EXTRACTION_SQUAD_SPECTATOR_TAG)
            return
        }

        val status = extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (status == ExtractionPlayerStatus.ALIVE) {
            player.removeTag(EXTRACTION_SQUAD_SPECTATOR_TAG)
            extractionSpectatorTargets.remove(player.uuid)
            if (player.gameMode.gameModeForPlayer == GameType.SPECTATOR) {
                player.setCamera(player)
                player.setGameMode(GameType.SURVIVAL)
                logger.info("[SVOEX] Player restored from spectator player=${player.uuid} reason=alive_state")
            }
            return
        }

        if (player.gameMode.gameModeForPlayer != GameType.SPECTATOR) {
            player.setGameMode(GameType.SPECTATOR)
            logger.info("[SVOEX] Player forced into spectator state player=${player.uuid} status=$status")
        }
        player.addTag(EXTRACTION_SQUAD_SPECTATOR_TAG)

        val target = selectExtractionSpectatorTarget(player, extraction)
        if (target != null) {
            player.setCamera(target)
            val oldTarget = extractionSpectatorTargets.put(player.uuid, target.uuid)
            if (oldTarget != target.uuid) {
                logger.info("[SVOEX] Spectator camera locked player=${player.uuid} target=${target.uuid} status=$status")
            }
            if (extractionTickCounter % 10 == 0) {
                player.displayClientMessage(
                    Component.literal("[SVOEX] You are spectating squadmate ${target.scoreboardName}. Wait for revive or squad outcome."),
                    true,
                )
            }
        } else {
            player.setCamera(player)
            if (extractionSpectatorTargets.remove(player.uuid) != null) {
                logger.info("[SVOEX] Spectator camera cleared player=${player.uuid} reason=no_alive_squadmate")
            }
            if (extractionTickCounter % 10 == 0) {
                player.displayClientMessage(
                    Component.literal("[SVOEX] No alive squadmate to spectate. Squad is out unless a revive is possible."),
                    true,
                )
            }
        }
    }

    private fun selectExtractionSpectatorTarget(player: ServerPlayer, extraction: ExtractionMatchState): ServerPlayer? {
        val squadId = findExtractionSquadId(player.uuid, extraction) ?: return null
        val targets = livingOnlinePlayersInSquad(squadId, extraction)
            .filter { it.uuid != player.uuid }
            .sortedWith(compareBy<ServerPlayer> { it.uuid.toString() })
        val currentTarget = extractionSpectatorTargets[player.uuid]
        return targets.firstOrNull { it.uuid == currentTarget } ?: targets.firstOrNull()
    }

    private fun isExtractionSquadParticipant(playerUuid: UUID, extraction: ExtractionMatchState): Boolean {
        return extraction.roster.sides.any { side -> side.players.any { it.uuid == playerUuid } }
    }

    private fun clearExtractionChannels(reason: String, dropTag: Boolean = true) {
        extractionChannels.values.toList().forEach { channel ->
            cancelExtractionChannel(channel, reason, dropTag = dropTag)
        }
    }

    private fun clearExtractionChannels(action: ExtractionChannelAction, reason: String) {
        extractionChannels.values
            .filter { it.action == action }
            .toList()
            .forEach { channel -> cancelExtractionChannel(channel, reason, dropTag = true) }
    }

    private fun isReviveAllowedInPhase(phase: ExtractionPhase): Boolean {
        return phase == ExtractionPhase.ACTIVE || phase == ExtractionPhase.ESCALATION
    }

    private fun updateExtractionChannelBossPlayers(channel: ExtractionChannel) {
        val extraction = (state as? GameServerState.InGame)?.extractionState ?: return
        channel.boss.removeAllPlayers()
        extraction.roster.sides
            .firstOrNull { side -> (side.squadId ?: side.id) == channel.actorSquadId }
            ?.players
            ?.mapNotNull { player -> server.playerList.getPlayer(player.uuid) }
            ?.forEach { player -> channel.boss.addPlayer(player) }
            ?: server.playerList.getPlayer(channel.actorUuid)?.let { channel.boss.addPlayer(it) }
    }

    private fun startExtractionChannel(
        action: ExtractionChannelAction,
        player: ServerPlayer,
        stack: ItemStack,
        card: ExtractionDeathCardState,
        actorSquad: String,
        ownerUuid: UUID?,
        blockEntity: ExtractionPoiBlockEntity,
    ): Boolean {
        val extraction = (state as? GameServerState.InGame)?.extractionState
        val activeCard = extraction?.let { effectiveDogTagCardForPickup(it, card.deathId) } ?: card
        if (activeCard.status == ExtractionDeathCardStatus.CONFIRMED || activeCard.status == ExtractionDeathCardStatus.REVIVED) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is already resolved."))
            logger.info("[SVOEX] Channel rejected reason=card_resolved action=$action deathId=${card.deathId} actor=${player.uuid}")
            return true
        }
        if (activeCard.status == ExtractionDeathCardStatus.CARRIED && activeCard.carrierUuid != null && activeCard.carrierUuid != player.uuid.toString()) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is carried by another player."))
            logger.info("[SVOEX] Channel rejected reason=card_carried_by_other action=$action deathId=${card.deathId} actor=${player.uuid} carrier=${activeCard.carrierUuid}")
            return true
        }
        if (action == ExtractionChannelAction.REVIVE && extraction != null && !isReviveAllowedInPhase(extraction.phase)) {
            player.sendSystemMessage(Component.literal("[SVOEX] Revive is unavailable during ${extraction.phase}."))
            logger.info("[SVOEX] Channel rejected reason=revive_phase_closed phase=${extraction.phase} deathId=${card.deathId} actor=${player.uuid}")
            return true
        }
        val level = blockEntity.level as? ServerLevel ?: player.serverLevel()
        val channelId = "${action.name.lowercase()}:${card.deathId}"
        if (extractionChannels.containsKey(channelId)) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is already being processed."))
            logger.info("[SVOEX] Channel rejected reason=already_active action=$action deathId=${card.deathId} actor=${player.uuid}")
            return true
        }

        val durationSeconds = when (action) {
            ExtractionChannelAction.REVIVE -> config.extraction.reviveChannelSeconds
            ExtractionChannelAction.BOUNTY -> config.extraction.bountyChannelSeconds
        }.coerceAtLeast(1L)
        val now = Clock.System.now().toEpochMilliseconds()
        val insertedTag = stack.copy()
        insertedTag.count = 1
        stack.shrink(1)

        val boss = ServerBossEvent(
            Component.literal("[SVOEX] ${action.name.lowercase()} ${durationSeconds}s"),
            when (action) {
                ExtractionChannelAction.REVIVE -> BossEvent.BossBarColor.GREEN
                ExtractionChannelAction.BOUNTY -> BossEvent.BossBarColor.YELLOW
            },
            BossEvent.BossBarOverlay.PROGRESS,
        )
        boss.progress = 0.0f

        val pos = blockEntity.blockPos
        val channel = ExtractionChannel(
            id = channelId,
            action = action,
            poiId = blockEntity.poiId,
            deathId = card.deathId,
            actorUuid = player.uuid,
            actorSquadId = actorSquad,
            ownerUuid = ownerUuid,
            startedAtEpochMillis = now,
            endsAtEpochMillis = now + durationSeconds * 1000L,
            radius = config.extraction.channelRadius.coerceAtLeast(1.0),
            levelKey = level.dimension(),
            x = pos.x.toDouble() + 0.5,
            y = pos.y.toDouble() + 0.5,
            z = pos.z.toDouble() + 0.5,
            insertedTag = insertedTag,
            boss = boss,
        )

        updateExtractionState { current ->
            current.copy(
                deathCards = current.deathCards + (activeCard.deathId to activeCard.copy(
                    status = ExtractionDeathCardStatus.CARRIED,
                    carrierUuid = player.uuid.toString(),
                ))
            )
        }
        extractionChannels[channelId] = channel
        updateExtractionChannelBossPlayers(channel)

        level.playSound(null, channel.x, channel.y, channel.z, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 0.8f, 1.0f)
        player.sendSystemMessage(
            Component.literal(
                when (action) {
                    ExtractionChannelAction.REVIVE -> "[SVOEX] Revive channel started. Hold position."
                    ExtractionChannelAction.BOUNTY -> "[SVOEX] Bounty upload started. Hold position."
                }
            )
        )
        (state as? GameServerState.InGame)?.extractionState?.let { currentExtraction ->
            notifyExtractionSquad(
                actorSquad,
                currentExtraction,
                chat = when (action) {
                    ExtractionChannelAction.REVIVE -> "[SVOEX] Revive channel started at ${blockEntity.poiId}. Cover the beacon."
                    ExtractionChannelAction.BOUNTY -> "[SVOEX] Bounty upload started at ${blockEntity.poiId}. Hold the terminal."
                },
                title = when (action) {
                    ExtractionChannelAction.REVIVE -> "Revive started"
                    ExtractionChannelAction.BOUNTY -> "Bounty upload"
                },
                subtitle = "Hold position ${durationSeconds}s",
            )
        }
        logger.info(
            "[SVOEX] ${action.name.lowercase()} channel started poiId=${blockEntity.poiId} player=${player.uuid} deathId=${card.deathId} duration=${durationSeconds}s radius=${channel.radius}"
        )
        return true
    }

    private fun cancelExtractionChannel(
        channel: ExtractionChannel,
        reason: String,
        dropTag: Boolean = true,
    ) {
        if (extractionChannels.remove(channel.id) == null) return
        channel.boss.removeAllPlayers()
        val level = server.getLevel(channel.levelKey)
        if (dropTag && level != null) {
            dropDogTag(level, channel.x, channel.y, channel.z, channel.insertedTag.copy())
        }
        updateExtractionState { current ->
            val card = current.deathCards[channel.deathId]
            if (card == null || card.status == ExtractionDeathCardStatus.CONFIRMED || card.status == ExtractionDeathCardStatus.REVIVED) {
                current
            } else {
                current.copy(
                    deathCards = current.deathCards + (channel.deathId to card.copy(
                        status = ExtractionDeathCardStatus.DROPPED,
                        carrierUuid = null,
                    ))
                )
            }
        }
        server.playerList.getPlayer(channel.actorUuid)?.sendSystemMessage(
            Component.literal("[SVOEX] ${channel.action.name.lowercase()} channel cancelled: $reason.")
        )
        (state as? GameServerState.InGame)?.extractionState?.let { extraction ->
            notifyExtractionSquad(
                channel.actorSquadId,
                extraction,
                chat = "[SVOEX] ${channel.action.name.lowercase()} channel cancelled at ${channel.poiId}: $reason.",
                title = "${channel.action.name.lowercase().replaceFirstChar { it.uppercase() }} cancelled",
                subtitle = reason,
            )
        }
        logger.info("[SVOEX] ${channel.action.name.lowercase()} channel cancelled deathId=${channel.deathId} actor=${channel.actorUuid} reason=$reason dropTag=$dropTag")
    }

    private fun completeExtractionChannel(channel: ExtractionChannel) {
        when (channel.action) {
            ExtractionChannelAction.REVIVE -> completeReviveChannel(channel)
            ExtractionChannelAction.BOUNTY -> completeBountyChannel(channel)
        }
    }

    private fun completeReviveChannel(channel: ExtractionChannel) {
        val current = state as? GameServerState.InGame
        val extraction = current?.extractionState
        val card = extraction?.deathCards?.get(channel.deathId)
        val owner = channel.ownerUuid?.let { server.playerList.getPlayer(it) }
        if (extraction != null && !isReviveAllowedInPhase(extraction.phase)) {
            cancelExtractionChannel(channel, "revive_phase_closed")
            return
        }
        val ownerStatus = owner?.let { extraction?.playerStatuses?.get(it.uuid.toString()) ?: ExtractionPlayerStatus.ALIVE }
        if (
            extraction == null ||
            card == null ||
            owner == null ||
            !card.reviveable ||
            ownerStatus == ExtractionPlayerStatus.ALIVE ||
            ownerStatus == ExtractionPlayerStatus.CONFIRMED
        ) {
            cancelExtractionChannel(channel, "revive_target_unavailable")
            return
        }
        if (extractionChannels.remove(channel.id) == null) return
        channel.boss.removeAllPlayers()

        updateExtractionState { currentState ->
            currentState.copy(
                playerStatuses = currentState.playerStatuses + (owner.uuid.toString() to ExtractionPlayerStatus.ALIVE),
                deathCards = currentState.deathCards + (card.deathId to card.copy(
                    status = ExtractionDeathCardStatus.REVIVED,
                    carrierUuid = null,
                )),
            )
        }
        preparePlayer(owner)
        teleportPlayerToExtractionChannel(owner, channel)
        giveExtractionReviveKit(owner, extraction)
        owner.heal(8.0f)

        server.getLevel(channel.levelKey)?.playSound(null, channel.x, channel.y, channel.z, SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.8f, 1.0f)
        notifyExtractionSquad(
            channel.actorSquadId,
            extraction,
            chat = "[SVOEX] Squadmate revived at beacon ${channel.poiId}.",
            title = "Revive complete",
            subtitle = "Squadmate returned at ${channel.poiId}",
        )
        owner.sendSystemMessage(Component.literal("[SVOEX] You were revived by your squad."))
        logger.info("[SVOEX] Revive completed deathId=${card.deathId} owner=${owner.uuid} actor=${channel.actorUuid} poiId=${channel.poiId}")
    }

    private fun completeBountyChannel(channel: ExtractionChannel) {
        val extraction = (state as? GameServerState.InGame)?.extractionState
        if (extraction == null) {
            cancelExtractionChannel(channel, "bounty_state_missing")
            return
        }
        val card = extraction.deathCards[channel.deathId]
        if (card == null) {
            cancelExtractionChannel(channel, "bounty_card_missing")
            return
        }
        if (extractionChannels.remove(channel.id) == null) return
        channel.boss.removeAllPlayers()

        updateExtractionState { current ->
            val ownerStatus = card.ownerPlayerUuid?.let { ownerUuid ->
                current.playerStatuses + (ownerUuid to ExtractionPlayerStatus.CONFIRMED)
            } ?: current.playerStatuses
            current.copy(
                playerStatuses = ownerStatus,
                score = current.score + (channel.actorSquadId to ((current.score[channel.actorSquadId] ?: 0) + card.scoreValue)),
                deathCards = current.deathCards + (card.deathId to card.copy(
                    status = ExtractionDeathCardStatus.CONFIRMED,
                    carrierUuid = null,
                )),
            )
        }
        card.ownerPlayerUuid
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?.let { server.playerList.getPlayer(it) }
            ?.let { owner ->
                preparePlayer(owner)
                enforceExtractionSpectatorState(owner, (state as? GameServerState.InGame)?.extractionState ?: extraction)
            }

        server.getLevel(channel.levelKey)?.playSound(null, channel.x, channel.y, channel.z, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.8f, 1.0f)
        notifyExtractionSquad(
            channel.actorSquadId,
            extraction,
            chat = "[SVOEX] Bounty confirmed at ${channel.poiId}: +${card.scoreValue}.",
            title = "Bounty confirmed",
            subtitle = "+${card.scoreValue} squad score",
        )
        val ownerSquad = card.ownerSquadId
        if (ownerSquad != null && ownerSquad != channel.actorSquadId) {
            notifyExtractionSquad(
                ownerSquad,
                extraction,
                chat = "[SVOEX] Squad dog tag confirmed by enemy. Revive is no longer available.",
                title = "Dog tag confirmed",
                subtitle = "Revive unavailable",
            )
        }
        logger.info("[SVOEX] Bounty completed deathId=${card.deathId} squad=${channel.actorSquadId} actor=${channel.actorUuid} scoreAdded=${card.scoreValue} poiId=${channel.poiId}")
    }

    private fun teleportPlayerToExtractionChannel(player: ServerPlayer, channel: ExtractionChannel) {
        val level = server.getLevel(channel.levelKey) ?: server.overworld()
        player.teleportTo(
            level,
            channel.x,
            channel.y + 1.0,
            channel.z,
            player.yRot,
            player.xRot,
        )
        logger.info("[SVOEX] Player revived at beacon player=${player.uuid} poiId=${channel.poiId} pos=${channel.x},${channel.y + 1.0},${channel.z}")
    }

    private fun notifyExtractionSquad(
        squadId: String,
        extraction: ExtractionMatchState,
        chat: String,
        title: String? = null,
        subtitle: String? = null,
    ) {
        val players = extractionSquadOnlinePlayers(squadId, extraction)
        players.forEach { player ->
            player.sendSystemMessage(Component.literal(chat))
            if (title != null) {
                sendTitle(
                    player,
                    Component.literal("[SVOEX] $title"),
                    subtitle?.let { Component.literal(it) },
                )
            }
        }
        logger.info("[SVOEX] Squad notification squad=$squadId players=${players.size} title=${title ?: "-"} chat=$chat")
    }

    private fun extractionSquadOnlinePlayers(squadId: String, extraction: ExtractionMatchState): List<ServerPlayer> {
        return extraction.roster.sides
            .firstOrNull { side -> (side.squadId ?: side.id) == squadId }
            ?.players
            ?.mapNotNull { player -> server.playerList.getPlayer(player.uuid) }
            ?: emptyList()
    }

    private fun sendTitle(player: ServerPlayer, title: Component, subtitle: Component? = null) {
        player.connection.send(ClientboundSetTitlesAnimationPacket(10, 50, 10))
        subtitle?.let { player.connection.send(ClientboundSetSubtitleTextPacket(it)) }
        player.connection.send(ClientboundSetTitleTextPacket(title))
    }

    private fun formatMillis(millis: Long): String {
        val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return if (minutes > 0L) "${minutes}m${seconds}s" else "${seconds}s"
    }

    private fun prepareWorld() {
        teams.prepareTeams()
    }

    private fun scheduleExtractionJobs(current: GameServerState.InGame) {
        val extraction = current.extractionState ?: return
        if (extraction.phase == ExtractionPhase.WARMUP) {
            transitionExtractionPhase(current, ExtractionPhase.ACTIVE)
            return
        }

        if (extraction.phase == ExtractionPhase.FINISHED) return

        if (extraction.phaseEndsAtEpochMillis <= 0L) {
            transitionExtractionPhase(current, extraction.phase)
            return
        }

        val nowMillis = Clock.System.now().toEpochMilliseconds()
        val remainingMillis = extraction.phaseEndsAtEpochMillis - nowMillis
        if (remainingMillis <= 0L) {
            completeExtractionPhase(current)
            return
        }

        logger.info("[SVOEX] Scheduling extraction phase end phase=${extraction.phase} in=${remainingMillis.milliseconds}")
        endJob = scope.launch {
            delay(remainingMillis.milliseconds)
            val st = state
            if (st is GameServerState.InGame && st.game == current.game && st.extractionState?.phase == extraction.phase) {
                completeExtractionPhase(st)
            }
        }
    }

    private fun extractionTotalDurationSeconds(): Long {
        val extraction = config.extraction
        return extraction.activeSeconds.coerceAtLeast(1L) +
            extraction.escalationSeconds.coerceAtLeast(1L) +
            extraction.evacuationSeconds.coerceAtLeast(1L)
    }

    private fun transitionExtractionPhase(current: GameServerState.InGame, nextPhase: ExtractionPhase) {
        val extraction = current.extractionState ?: return
        val nowMillis = Clock.System.now().toEpochMilliseconds()
        val durationMillis = when (nextPhase) {
            ExtractionPhase.ACTIVE -> config.extraction.activeSeconds.coerceAtLeast(1L) * 1000L
            ExtractionPhase.ESCALATION -> config.extraction.escalationSeconds.coerceAtLeast(1L) * 1000L
            ExtractionPhase.EVACUATION -> config.extraction.evacuationSeconds.coerceAtLeast(1L) * 1000L
            ExtractionPhase.WARMUP,
            ExtractionPhase.FINISHED -> 0L
        }

        val updated = when (nextPhase) {
            ExtractionPhase.ESCALATION -> {
                val expected = selectExpectedExtractionZones(extraction)
                logger.info("[SVOEX] Evacuation candidates revealed count=${expected.size}")
                logger.info("[SVOEX] Extraction escalation started expectedZones=${expected.joinToString(",")}")
                notification.sendGenericMessage("[SVOEX] Extraction escalation started. Possible evac zones: ${expected.size}")
                extraction.copy(
                    phase = nextPhase,
                    phaseEndsAtEpochMillis = nowMillis + durationMillis,
                    expectedExtractionZones = expected,
                )
            }
            ExtractionPhase.EVACUATION -> {
                val active = selectActiveExtractionZones(extraction)
                logger.info("[SVOEX] Evacuation phase started selectedZones=${active.joinToString(",")}")
                logger.info("[SVOEX] Extraction evacuation started activeZones=${active.joinToString(",")}")
                notification.sendGenericMessage("[SVOEX] Evacuation started. Active evac zones: ${active.size}")
                extraction.copy(
                    phase = nextPhase,
                    phaseEndsAtEpochMillis = nowMillis + durationMillis,
                    activeExtractionZones = active,
                )
            }
            else -> {
                logger.info("[SVOEX] Phase changed old=${extraction.phase} new=$nextPhase")
                notification.sendGenericMessage("[SVOEX] Extraction phase: $nextPhase")
                extraction.copy(
                    phase = nextPhase,
                    phaseEndsAtEpochMillis = nowMillis + durationMillis,
                )
            }
        }

        turnState(current.copy(phase = GamePhase.Game, extractionState = updated))
        refreshOperationMapsForAllSquads(updated)
        if (nextPhase == ExtractionPhase.EVACUATION) {
            clearExtractionChannels(ExtractionChannelAction.REVIVE, "evacuation_started")
        }
    }

    private fun completeExtractionPhase(current: GameServerState.InGame) {
        when (current.extractionState?.phase) {
            ExtractionPhase.ACTIVE -> transitionExtractionPhase(current, ExtractionPhase.ESCALATION)
            ExtractionPhase.ESCALATION -> transitionExtractionPhase(current, ExtractionPhase.EVACUATION)
            ExtractionPhase.EVACUATION -> finishExtractionMatch(current)
            ExtractionPhase.WARMUP -> transitionExtractionPhase(current, ExtractionPhase.ACTIVE)
            ExtractionPhase.FINISHED,
            null -> {}
        }
    }

    private fun selectExpectedExtractionZones(extraction: ExtractionMatchState): List<String> {
        return extraction.mapDefinition
            ?.pois
            ?.filter { it.type == ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE || it.type == ExtractionPoiType.EXTRACTION_ZONE_MARKER.id }
            ?.sortedBy { it.id }
            ?.map { it.id }
            ?.take(5)
            ?: emptyList()
    }

    private fun selectActiveExtractionZones(extraction: ExtractionMatchState): List<String> {
        val expected = extraction.expectedExtractionZones.takeIf { it.isNotEmpty() } ?: selectExpectedExtractionZones(extraction)
        return expected.sorted().take(3)
    }

    private fun finishExtractionMatch(current: GameServerState.InGame) {
        val extraction = current.extractionState ?: return
        val evacuatedPlayers = current.game.players
            .mapNotNull { playerId -> server.playerList.getPlayer(playerId.uuid) }
            .filter { player ->
                (extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE) == ExtractionPlayerStatus.ALIVE &&
                    isPlayerInsideActiveExtractionZone(player, extraction)
            }
            .map { it.uuid.toString() }
            .toSet()

        val finalScore = extraction.score.mapValues { (squadId, baseScore) ->
            val evacuatedInSquad = evacuatedPlayers.count { playerUuid ->
                findExtractionSquadId(UUID.fromString(playerUuid), extraction) == squadId
            }
            val multiplierPercent = 100 + config.extraction.finaleExtractionMultiplierPercent.coerceAtLeast(0) * evacuatedInSquad
            val score = baseScore * multiplierPercent / 100
            logger.info("[SVOEX] Evacuation multiplier applied squad=$squadId evacuated=$evacuatedInSquad multiplier=${multiplierPercent / 100.0}")
            logger.info("[SVOEX] Extraction finale score squad=$squadId base=$baseScore evacuated=$evacuatedInSquad final=$score")
            score
        }

        logger.info("[SVOEX] Match finished winner=- scores=$finalScore")
        logger.info(
            "[SVOEX] Extraction match finished evacuatedPlayers=${evacuatedPlayers.size} activeZones=${extraction.activeExtractionZones.joinToString(",")}"
        )
        notification.sendGenericMessage("[SVOEX] Extraction finished. Evacuated players: ${evacuatedPlayers.size}")
        updateExtractionState {
            it.copy(
                phase = ExtractionPhase.FINISHED,
                phaseEndsAtEpochMillis = Clock.System.now().toEpochMilliseconds(),
                evacuatedPlayers = evacuatedPlayers,
                score = finalScore,
            )
        }
        finishGame(null)
    }

    private fun isPlayerInsideActiveExtractionZone(player: ServerPlayer, extraction: ExtractionMatchState): Boolean {
        val activeZoneIds = extraction.activeExtractionZones.toSet()
        if (activeZoneIds.isEmpty()) return false
        return extraction.mapDefinition
            ?.pois
            ?.filter { it.id in activeZoneIds }
            ?.any { poi ->
                val radius = poi.settings["radius"]?.toString()?.trim('"')?.toDoubleOrNull() ?: 12.0
                val minX = poi.pos.x.toDouble() - radius
                val maxX = poi.pos.x.toDouble() + radius
                val minZ = poi.pos.z.toDouble() - radius
                val maxZ = poi.pos.z.toDouble() + radius
                player.x in minX..maxX && player.z in minZ..maxZ
            }
            ?: false
    }

    private fun prepareExtractionWorld(extractionState: ExtractionMatchState) {
        teams.prepareTeams()
        teams.prepareExtractionSquads(extractionState.roster)
        repairExtractionPoisFromDefinition(extractionState)
    }

    fun repairExtractionPoisFromDefinition(mapId: String): Boolean {
        val definition = ExtractionMapDefinitionService.loadDefinition(mapId)
            .onFailure { error ->
                logger.warn("[SVOEX] Repair from definition failed mapId=$mapId reason=${error.message}")
            }
            .getOrNull()
            ?: return false
        logger.info("[SVOEX] Repair started from definition mapId=$mapId pois=${definition.pois.size}")
        repairExtractionPoisFromDefinition(ExtractionMatchState(mapDefinition = definition))
        return true
    }

    private fun repairExtractionPoisFromDefinition(extractionState: ExtractionMatchState) {
        val definition = extractionState.mapDefinition ?: return
        val level = server.overworld()
        var placed = 0
        var updated = 0
        var skipped = 0

        definition.pois.forEach { poi ->
            val block = blockForPoiDefinition(poi)
            val type = poiTypeForDefinition(poi)
            if (block == null || type == null) {
                skipped++
                logger.warn("[SVOEX] Repair skipped poiId=${poi.id} reason=unknown_type type=${poi.type}")
                return@forEach
            }

            if (poi.dimension != "minecraft:overworld") {
                skipped++
                logger.warn("[SVOEX] Repair skipped poiId=${poi.id} reason=unsupported_dimension dimension=${poi.dimension}")
                return@forEach
            }

            val pos = BlockPos(poi.pos.x.toInt(), poi.pos.y.toInt(), poi.pos.z.toInt())
            val existingBlock = level.getBlockState(pos).block
            if (existingBlock !is ExtractionPoiBlock || existingBlock.poiType != type) {
                level.setBlock(pos, block.defaultBlockState(), 3)
                placed++
                logger.info("[SVOEX] Repair placed missing poi poiId=${poi.id} type=${poi.type} pos=${pos.x},${pos.y},${pos.z}")
            } else {
                updated++
            }

            val blockEntity = level.getBlockEntity(pos) as? ExtractionPoiBlockEntity
            if (blockEntity == null) {
                skipped++
                logger.warn("[SVOEX] Repair failed poiId=${poi.id} reason=missing_block_entity pos=${pos.x},${pos.y},${pos.z}")
                return@forEach
            }

            blockEntity.poiId = poi.id
            blockEntity.poiType = type.id
            blockEntity.preset = poi.preset ?: type.defaultPreset
            blockEntity.settingsJson = poi.settings.toString()
            blockEntity.setChanged()
        }

        logger.info(
            "[SVOEX] Repair from definition finished mapId=${definition.mapId} placed=$placed updated=$updated skipped=$skipped"
        )
    }

    private fun blockForPoiDefinition(poi: ExtractionPoiDefinition): Block? {
        return when (poi.type) {
            ExtractionPoiType.LOOT_CONTAINER.id -> SvoGameMod.Companion.Blocks.LOOT_CONTAINER.get()
            ExtractionPoiType.REVIVE_BEACON.id -> SvoGameMod.Companion.Blocks.REVIVE_BEACON.get()
            ExtractionPoiType.BOUNTY_TERMINAL.id -> SvoGameMod.Companion.Blocks.BOUNTY_TERMINAL.get()
            ExtractionMapDefinitionService.RUNTIME_SQUAD_SPAWN -> SvoGameMod.Companion.Blocks.SQUAD_SPAWN_MARKER.get()
            ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE -> SvoGameMod.Companion.Blocks.EXTRACTION_ZONE_MARKER.get()
            ExtractionPoiType.SQUAD_SPAWN_MARKER.id -> SvoGameMod.Companion.Blocks.SQUAD_SPAWN_MARKER.get()
            ExtractionPoiType.EXTRACTION_ZONE_MARKER.id -> SvoGameMod.Companion.Blocks.EXTRACTION_ZONE_MARKER.get()
            else -> null
        }
    }

    private fun poiTypeForDefinition(poi: ExtractionPoiDefinition): ExtractionPoiType? {
        return when (poi.type) {
            ExtractionMapDefinitionService.RUNTIME_SQUAD_SPAWN -> ExtractionPoiType.SQUAD_SPAWN_MARKER
            ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE -> ExtractionPoiType.EXTRACTION_ZONE_MARKER
            else -> ExtractionPoiType.fromId(poi.type)
        }
    }

    fun preparePlayer(player: ServerPlayer) {
        val extractionState = (state as? GameServerState.InGame)?.extractionState
        if (extractionState != null) {
            prepareExtractionPlayer(player, extractionState)
            return
        }
        player.heal(20.0f)
        player.foodData.foodLevel = 20
        player.removeAllEffects()
        addPlayerToTeamIfRequired(player)
        if (teams.getPlayerTeam(player) == SvoTeam.Spectators) {
            player.setGameMode(GameType.SPECTATOR)
        }
    }

    private fun prepareExtractionPlayer(player: ServerPlayer, extractionState: ExtractionMatchState) {
        player.heal(20.0f)
        player.foodData.foodLevel = 20
        player.removeAllEffects()

        val squadId = teams.addPlayerToExtractionSquad(player, extractionState.roster)
        val status = extractionState.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (status != ExtractionPlayerStatus.ALIVE) {
            teams.addPlayerToTeam(player, SvoTeam.Spectators)
            player.addTag(EXTRACTION_SQUAD_SPECTATOR_TAG)
            player.setGameMode(GameType.SPECTATOR)
            enforceExtractionSpectatorState(player, extractionState)
            logger.info("[SVOEX] Player entered spectator state player=${player.uuid} reason=status_$status")
            return
        }

        player.setCamera(player)
        player.removeTag(EXTRACTION_SQUAD_SPECTATOR_TAG)
        extractionSpectatorTargets.remove(player.uuid)
        player.setGameMode(GameType.SURVIVAL)
        if (squadId != null) {
            logger.info("[SVOEX] Player assigned to extraction squad playerUuid=${player.uuid} squadId=$squadId")
        } else if (extractionState.roster.spectators.any { it.uuid == player.uuid }) {
            teams.addPlayerToTeam(player, SvoTeam.Spectators)
            player.setGameMode(GameType.SPECTATOR)
            player.setCamera(player)
            extractionSpectatorTargets.remove(player.uuid)
            return
        }

        giveExtractionStartKitIfNeeded(player, extractionState)
    }

    fun handleExtractionPlayerJoin(player: ServerPlayer) {
        val extractionState = (state as? GameServerState.InGame)?.extractionState ?: return
        val key = player.uuid.toString()
        if ((extractionState.playerStatuses[key] ?: ExtractionPlayerStatus.ALIVE) != ExtractionPlayerStatus.OFFLINE) return

        val activeCard = extractionState.deathCards.values.firstOrNull { card ->
            card.ownerPlayerUuid == key &&
                card.reviveable &&
                card.status != ExtractionDeathCardStatus.REVIVED &&
                card.status != ExtractionDeathCardStatus.CONFIRMED
        }
        if (activeCard == null) {
            updateExtractionState { current ->
                current.copy(playerStatuses = current.playerStatuses + (key to ExtractionPlayerStatus.CONFIRMED))
            }
            logger.info("[SVOEX] Offline player rejoined without active revive card player=$key status=confirmed")
            return
        }

        updateExtractionState { current ->
            current.copy(playerStatuses = current.playerStatuses + (key to ExtractionPlayerStatus.DOWN))
        }
        activeCard.ownerSquadId?.let { squadId ->
            notifyExtractionSquad(
                squadId,
                extractionState,
                chat = "[SVOEX] Offline squadmate reconnected. Dog tag is still required for revive.",
                title = "Squadmate reconnected",
                subtitle = "Revive dog tag remains active",
            )
        }
        logger.info("[SVOEX] Offline player rejoined as down player=$key deathId=${activeCard.deathId}")
    }

    private fun giveExtractionStartKitIfNeeded(player: ServerPlayer, extractionState: ExtractionMatchState) {
        val key = player.uuid.toString()
        if (key in extractionState.issuedStartKits) {
            refreshOperationMapForPlayer(player, extractionState)
            return
        }

        val kitId = config.extraction.startKitId
        val kitApplied = ExtractionKitService.applyKit(player, kitId, clearInventory = true)
        if (!kitApplied) {
            giveFallbackStartKit(player)
        }
        val squadId = findExtractionSquadId(player.uuid, extractionState)
        val knownPois = if (squadId != null) {
            extractionState.squadKnowledge[squadId] ?: initialSquadKnowledge(extractionState)
        } else {
            emptySet()
        }
        val operationMap = createOperationMapStack(player, squadId, knownPois, extractionState)
        giveMandatoryItem(player, operationMap)
        logger.info("[SVOEX] Start kit given player=${player.uuid} kitId=${if (kitApplied) kitId else "local_fallback_start"}")
        logger.info("[SVOEX] Operation map given player=${player.uuid} squad=${squadId ?: "-"} knownPois=${knownPois.size}")

        updateExtractionState { current ->
            val updatedKnowledge = if (squadId != null) {
                current.squadKnowledge + (squadId to ((current.squadKnowledge[squadId] ?: emptySet()) + knownPois))
            } else {
                current.squadKnowledge
            }
            current.copy(
                issuedStartKits = current.issuedStartKits + key,
                squadKnowledge = updatedKnowledge,
            )
        }
    }

    private fun giveFallbackStartKit(player: ServerPlayer) {
        player.inventory.clearContent()
        val startWeapon = ItemStack(Items.IRON_SWORD)
        startWeapon.setHoverName(Component.literal("SVOEX Start Kit"))
        player.inventory.add(startWeapon)
        player.inventory.add(ItemStack(Items.BREAD, 8))
        player.inventory.add(ItemStack(Items.ARROW, 16))
        player.inventory.setChanged()
    }

    private fun giveExtractionReviveKit(player: ServerPlayer, extractionState: ExtractionMatchState) {
        val kitId = config.extraction.reviveKitId
        val kitApplied = ExtractionKitService.applyKit(player, kitId, clearInventory = true)
        if (!kitApplied) {
            player.inventory.clearContent()
            player.inventory.add(ItemStack(Items.STONE_SWORD))
            player.inventory.add(ItemStack(Items.BREAD, 4))
            player.inventory.setChanged()
        }
        val squadId = findExtractionSquadId(player.uuid, extractionState)
        val knownPois = squadId?.let { extractionState.squadKnowledge[it] ?: initialSquadKnowledge(extractionState) } ?: emptySet()
        giveMandatoryItem(player, createOperationMapStack(player, squadId, knownPois, extractionState))
        logger.info("[SVOEX] Revive kit given player=${player.uuid} kitId=${if (kitApplied) kitId else "local_fallback_revive"}")
    }

    private fun giveMandatoryItem(player: ServerPlayer, stack: ItemStack) {
        if (player.inventory.add(stack)) return
        val slot = player.inventory.selected
        val displaced = player.inventory.getItem(slot).copy()
        player.inventory.setItem(slot, stack.copy())
        if (!displaced.isEmpty) {
            player.drop(displaced, false)
            logger.info("[SVOEX] Mandatory item displaced hotbar slot=$slot player=${player.uuid} displaced=${displaced.item}")
        }
        player.inventory.setChanged()
    }

    private fun createOperationMapStack(
        player: ServerPlayer,
        squadId: String?,
        knownPois: Set<String>,
        extractionState: ExtractionMatchState,
    ): ItemStack {
        val definition = extractionState.mapDefinition
        val bounds = definition?.bounds
        val centerX = bounds?.let { (it.minX + it.maxX) / 2L }?.toInt() ?: player.blockPosition().x
        val centerZ = bounds?.let { (it.minZ + it.maxZ) / 2L }?.toInt() ?: player.blockPosition().z
        val scale = bounds?.let(::operationMapScale) ?: 2
        // The backing map data uses vanilla terrain sampling, while the visible item remains svoex:operation_map.
        val backingMap = MapItem.create(player.serverLevel(), centerX, centerZ, scale.toByte(), false, false)
        val backingMapId = MapItem.getMapId(backingMap)
            ?: error("Vanilla map creation did not produce a map id")
        val stack = ItemStack(SvoGameMod.Companion.Items.OPERATION_MAP.get())
        stack.setHoverName(Component.literal("SVOEX Operation Map"))
        val tag = stack.getOrCreateTag()
        tag.putInt("map", backingMapId)
        tag.putString("svoexItem", "operation_map")
        tag.putString("matchSeed", extractionState.matchSeed.toString())
        tag.putString("squadId", squadId ?: "")
        tag.putString("knownPois", knownPois.sorted().joinToString(","))
        bounds?.let { mapBounds ->
            tag.putString("bounds", "${mapBounds.minX},${mapBounds.minY},${mapBounds.minZ}..${mapBounds.maxX},${mapBounds.maxY},${mapBounds.maxZ}")
        }
        tag.putString("markers", operationMapMarkers(knownPois, extractionState))
        logger.info("[SVOEX] Operation map created mapId=${definition?.mapId ?: "-"} backingMapId=$backingMapId scale=$scale bounds=$bounds player=${player.uuid} markers=${knownPois.size}")
        return stack
    }

    private fun operationMapScale(bounds: ru.lavafrai.svogame.gameMod.extraction.definition.ExtractionMapBounds): Int {
        val longestSide = maxOf(bounds.maxX - bounds.minX + 1L, bounds.maxZ - bounds.minZ + 1L)
        return (0..4).firstOrNull { scale -> 128L * (1L shl scale) >= longestSide * 2L } ?: 4
    }

    private fun operationMapMarkers(knownPois: Set<String>, extractionState: ExtractionMatchState): String {
        return extractionState.mapDefinition
            ?.pois
            ?.filter { poi -> poi.id in knownPois || poi.id in extractionState.expectedExtractionZones || poi.id in extractionState.activeExtractionZones }
            ?.sortedWith(compareBy<ExtractionPoiDefinition> { it.type }.thenBy { it.id })
            ?.joinToString(";") { poi ->
                val markerType = when (poi.id) {
                    in extractionState.activeExtractionZones -> "active_extraction"
                    in extractionState.expectedExtractionZones -> "expected_extraction"
                    else -> poi.type
                }
                "${poi.id}|$markerType|${poi.pos.x}|${poi.pos.z}"
            }
            ?: ""
    }

    private fun refreshOperationMapsForSquad(squadId: String, extractionState: ExtractionMatchState) {
        val knownPois = extractionState.squadKnowledge[squadId] ?: initialSquadKnowledge(extractionState)
        extractionSquadOnlinePlayers(squadId, extractionState).forEach { player ->
            if (replaceOperationMaps(player, squadId, knownPois, extractionState)) {
                player.displayClientMessage(Component.literal("[SVOEX] Operation map updated."), true)
            }
        }
    }

    private fun refreshOperationMapForPlayer(player: ServerPlayer, extractionState: ExtractionMatchState) {
        val squadId = findExtractionSquadId(player.uuid, extractionState)
        val knownPois = squadId?.let { extractionState.squadKnowledge[it] ?: initialSquadKnowledge(extractionState) } ?: emptySet()
        if (replaceOperationMaps(player, squadId, knownPois, extractionState)) {
            logger.info("[SVOEX] Operation map refreshed player=${player.uuid} squad=${squadId ?: "-"} knownPois=${knownPois.size}")
        }
    }

    private fun replaceOperationMaps(
        player: ServerPlayer,
        squadId: String?,
        knownPois: Set<String>,
        extractionState: ExtractionMatchState,
    ): Boolean {
        var replaced = false
        for (slot in 0 until player.inventory.containerSize) {
            val stack = player.inventory.getItem(slot)
            if (!isOperationMap(stack)) continue
            player.inventory.setItem(slot, createOperationMapStack(player, squadId, knownPois, extractionState))
            replaced = true
        }
        if (replaced) {
            player.inventory.setChanged()
        }
        return replaced
    }

    private fun isOperationMap(stack: ItemStack): Boolean =
        stack.item == SvoGameMod.Companion.Items.OPERATION_MAP.get() && stack.tag?.getString("svoexItem") == "operation_map"

    private fun refreshOperationMapsForAllSquads(extractionState: ExtractionMatchState) {
        extractionState.roster.sides
            .map { side -> side.squadId ?: side.id }
            .forEach { squadId -> refreshOperationMapsForSquad(squadId, extractionState) }
    }

    private fun initialSquadKnowledge(extractionState: ExtractionMatchState): Set<String> {
        return extractionState.mapDefinition
            ?.pois
            ?.filter { poi -> poi.type != ExtractionPoiType.LOOT_CONTAINER.id }
            ?.map { it.id }
            ?.toSet()
            ?: emptySet()
    }

    fun useExtractionIntel(player: ServerPlayer, stack: ItemStack): Boolean {
        val current = state as? GameServerState.InGame ?: return false
        val extraction = current.extractionState ?: return false
        val squadId = findExtractionSquadId(player.uuid, extraction)
        if (squadId == null) {
            player.sendSystemMessage(Component.literal("[SVOEX] Intel can only be used by a squad member."))
            return false
        }
        val status = extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (status != ExtractionPlayerStatus.ALIVE) {
            player.sendSystemMessage(Component.literal("[SVOEX] Eliminated players cannot use intel."))
            logger.info("[SVOEX] Intel rejected reason=player_not_alive player=${player.uuid} status=$status")
            return false
        }

        val revealRule = stack.tag?.getString("svoexReveal")?.ifBlank { null } ?: "random"
        val allowedRules = setOf("random", "loot", "revive", "bounty", "extraction", "all")
        if (revealRule.lowercase() !in allowedRules) {
            player.sendSystemMessage(Component.literal("[SVOEX] Unknown intel reveal rule."))
            logger.info("[SVOEX] Intel rejected reason=unknown_reveal_rule rule=$revealRule player=${player.uuid}")
            return false
        }
        val known = extraction.squadKnowledge[squadId] ?: emptySet()
        val candidates = intelRevealCandidates(extraction, revealRule)
        val toReveal = candidates
            .filter { it !in known }
            .sorted()
            .take(3)
        if (toReveal.isEmpty()) {
            player.sendSystemMessage(Component.literal("[SVOEX] Intel did not reveal new POI."))
            logger.info("[SVOEX] Intel used player=${player.uuid} squad=$squadId rule=$revealRule reveals=0")
            return true
        }

        var refreshedState: ExtractionMatchState? = null
        updateExtractionState { currentState ->
            val merged = (currentState.squadKnowledge[squadId] ?: emptySet()) + toReveal
            currentState.copy(squadKnowledge = currentState.squadKnowledge + (squadId to merged))
                .also { refreshedState = it }
        }
        refreshedState?.let { refreshOperationMapsForSquad(squadId, it) }
        player.sendSystemMessage(Component.literal("[SVOEX] Intel revealed ${toReveal.size} POI."))
        logger.info("[SVOEX] Intel used player=${player.uuid} squad=$squadId rule=$revealRule reveals=${toReveal.joinToString(",")}")
        logger.info("[SVOEX] Squad knowledge updated squad=$squadId knownPois=${known.size + toReveal.size}")
        return true
    }

    private fun intelRevealCandidates(extractionState: ExtractionMatchState, revealRule: String): List<String> {
        val pois = extractionState.mapDefinition?.pois ?: return emptyList()
        return when (revealRule.lowercase()) {
            "loot" -> pois.filter { it.type == ExtractionPoiType.LOOT_CONTAINER.id }
            "revive" -> pois.filter { it.type == ExtractionPoiType.REVIVE_BEACON.id }
            "bounty" -> pois.filter { it.type == ExtractionPoiType.BOUNTY_TERMINAL.id }
            "extraction" -> pois.filter { it.type == ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE || it.type == ExtractionPoiType.EXTRACTION_ZONE_MARKER.id }
            "all" -> pois
            else -> pois.filter { it.type == ExtractionPoiType.LOOT_CONTAINER.id }
        }.map { it.id }
    }

    private fun addPlayerToTeamIfRequired(player: ServerPlayer) {
        if (teams.getPlayerTeam(player) != null) return
        val game = getOngoingGameOrNull() ?: return
        when {
            game.attackTeam.any { it.uuid == player.uuid } -> teams.addPlayerToTeam(player, SvoTeam.Attack)
            game.defenseTeam.any { it.uuid == player.uuid } -> teams.addPlayerToTeam(player, SvoTeam.Defense)
            game.spectatorTeam.any { it.uuid == player.uuid } -> teams.addPlayerToTeam(player, SvoTeam.Spectators)
            else -> teams.addPlayerToTeam(player, SvoTeam.Spectators)
        }
    }

    fun finishGame(wonTeam: SvoTeam?) {
        when (wonTeam) {
            SvoTeam.Attack -> notification.notifyTeamVictory(SvoTeam.Attack)
            SvoTeam.Defense -> notification.notifyTeamVictory(SvoTeam.Defense)
            SvoTeam.Spectators -> notification.sendGenericMessage("Spectators cannot win")
            null -> notification.sendGenericMessage("Game ended in a draw")
        }

        if (state !is GameServerState.InGame) {
            logger.warn("Cannot finish game while not in InGame state, current state: $state")
            return
        }
        val game = (state as GameServerState.InGame).game
        MinecraftForge.EVENT_BUS.post(GameEndedEvent(game, wonTeam))

        logger.info("Finishing game, won team: $wonTeam")
        if (game.modeId == GameModeIds.EXTRACTION) {
            clearExtractionChannels("match_finished", dropTag = false)
            clearExtractionEvacuationUi()
        }
        turnState(GameServerState.Idle)
        scope.launch {
            delay(10.seconds)
            network.respondGameFinished(wonTeam, game)
        }
    }

    fun getOngoingGameOrNull(): OngoingGame? {
        return (state as? GameServerState.InGame)?.game
    }

    private fun updateExtractionState(transform: (ExtractionMatchState) -> ExtractionMatchState) {
        val current = state as? GameServerState.InGame ?: return
        val extraction = current.extractionState ?: return
        val updatedExtraction = transform(extraction)
        turnState(current.copy(extractionState = updatedExtraction))
    }

    fun handleExtractionPlayerDeath(player: ServerPlayer) {
        val current = state as? GameServerState.InGame ?: return
        val extraction = current.extractionState ?: return
        val key = player.uuid.toString()
        val oldStatus = extraction.playerStatuses[key] ?: ExtractionPlayerStatus.ALIVE
        if (oldStatus != ExtractionPlayerStatus.ALIVE) return
        val deathCard = createDeathCardState(player.uuid, extraction, offline = false)
        val dogTag = createDogTagStack(deathCard)
        val cardsDroppedByCarrier = markCarrierCardsDropped(extraction, key)
        dropCarriedDogTagsFromInventory(player)

        updateExtractionState { state ->
            state.copy(
                playerStatuses = state.playerStatuses + (key to ExtractionPlayerStatus.DOWN),
                deathCards = state.deathCards + cardsDroppedByCarrier + (deathCard.deathId to deathCard),
            )
        }
        dropDogTag(player.serverLevel(), player.x, player.y, player.z, dogTag)
        deathCard.ownerSquadId?.let { squadId ->
            notifyExtractionSquad(
                squadId,
                extraction,
                chat = "[SVOEX] Squadmate down. Recover the dog tag for revive.",
                title = if (deathCard.kind == "squad_wipe") "Squad wiped" else "Squadmate down",
                subtitle = if (deathCard.reviveable) "Dog tag dropped" else "Bounty tag dropped",
            )
        }
        logger.info(
            "[SVOEX] Death card dropped deathId=${deathCard.deathId} owner=$key squad=${deathCard.ownerSquadId ?: "-"} kind=${deathCard.kind} score=${deathCard.scoreValue}"
        )
        logger.info("[SVOEX] Player entered spectator state player=${player.uuid} reason=death")
    }

    fun handleExtractionPlayerLogout(player: ServerPlayer) {
        val extraction = (state as? GameServerState.InGame)?.extractionState ?: return
        val key = player.uuid.toString()
        val oldStatus = extraction.playerStatuses[key] ?: ExtractionPlayerStatus.ALIVE
        if (oldStatus == ExtractionPlayerStatus.DOWN) {
            updateExtractionState { state ->
                state.copy(playerStatuses = state.playerStatuses + (key to ExtractionPlayerStatus.OFFLINE))
            }
            findExtractionSquadId(player.uuid, extraction)?.let { squadId ->
                notifyExtractionSquad(
                    squadId,
                    extraction,
                    chat = "[SVOEX] Downed squadmate disconnected. Existing dog tag remains valid for revive after reconnect.",
                    title = "Squadmate offline",
                    subtitle = "Dog tag remains in play",
                )
            }
            logger.info("[SVOEX] Downed player marked offline player=$key")
            return
        }
        if (oldStatus != ExtractionPlayerStatus.ALIVE) return
        val deathCard = createDeathCardState(player.uuid, extraction, offline = true)
        val dogTag = createDogTagStack(deathCard)
        val cardsDroppedByCarrier = markCarrierCardsDropped(extraction, key)
        dropCarriedDogTagsFromInventory(player)
        updateExtractionState { state ->
            state.copy(
                playerStatuses = state.playerStatuses + (key to ExtractionPlayerStatus.OFFLINE),
                deathCards = state.deathCards + cardsDroppedByCarrier + (deathCard.deathId to deathCard),
            )
        }
        dropDogTag(player.serverLevel(), player.x, player.y, player.z, dogTag)
        deathCard.ownerSquadId?.let { squadId ->
            notifyExtractionSquad(
                squadId,
                extraction,
                chat = "[SVOEX] Squadmate disconnected. Offline dog tag dropped and can be revived after reconnect.",
                title = if (deathCard.kind == "squad_wipe") "Squad wiped" else "Squadmate offline",
                subtitle = if (deathCard.reviveable) "Recover dog tag" else "Bounty tag dropped",
            )
        }
        logger.info(
            "[SVOEX] Offline death card dropped deathId=${deathCard.deathId} owner=$key squad=${deathCard.ownerSquadId ?: "-"}"
        )
    }

    private fun createDeathCardState(playerUuid: UUID, extractionState: ExtractionMatchState, offline: Boolean): ExtractionDeathCardState {
        val playerKey = playerUuid.toString()
        val squadId = findExtractionSquadId(playerUuid, extractionState)
        val squadMemberUuids = extractionState.roster.sides
            .firstOrNull { side -> side.players.any { it.uuid == playerUuid } }
            ?.players
            ?.map { it.uuid.toString() }
            ?: emptyList()
        val livingSquadmates = squadMemberUuids.count { uuid ->
            uuid != playerKey && (extractionState.playerStatuses[uuid] ?: ExtractionPlayerStatus.ALIVE) == ExtractionPlayerStatus.ALIVE
        }
        val kind = when {
            livingSquadmates == 0 -> "squad_wipe"
            offline -> "offline"
            else -> "player"
        }
        val reviveable = kind == "player" || kind == "offline"
        return ExtractionDeathCardState(
            deathId = UUID.randomUUID().toString(),
            ownerPlayerUuid = playerKey,
            ownerSquadId = squadId,
            kind = kind,
            scoreValue = if (kind == "squad_wipe") 3 else 1,
            reviveable = reviveable,
        )
    }

    private fun createDogTagStack(card: ExtractionDeathCardState): ItemStack {
        val stack = ItemStack(SvoGameMod.Companion.Items.DOG_TAG.get())
        val squadLabel = card.ownerSquadId ?: "unknown"
        stack.setHoverName(Component.literal("SVOEX Dog Tag [${card.kind}] squad=$squadLabel"))
        val tag = stack.getOrCreateTag()
        dogTagCustomModelData(card.kind)?.let { tag.putInt("CustomModelData", it) }
        tag.putString("svoexItem", "dog_tag")
        (state as? GameServerState.InGame)?.game?.gameId?.let { tag.putString("svoexMatchId", it.toString()) }
        tag.putString("svoexDeathId", card.deathId)
        tag.putString("svoexOwnerPlayerUuid", card.ownerPlayerUuid ?: "")
        tag.putString("svoexOwnerSquadId", card.ownerSquadId ?: "")
        tag.putString("svoexKind", card.kind)
        tag.putInt("svoexScoreValue", card.scoreValue)
        tag.putBoolean("svoexReviveable", card.reviveable)
        return stack
    }

    private fun dogTagCustomModelData(kind: String): Int? {
        return when (kind) {
            "offline" -> DOG_TAG_OFFLINE_CUSTOM_MODEL_DATA
            "squad_wipe" -> DOG_TAG_SQUAD_WIPE_CUSTOM_MODEL_DATA
            "unknown" -> DOG_TAG_UNKNOWN_CUSTOM_MODEL_DATA
            else -> null
        }
    }

    private fun dropDogTag(level: ServerLevel, x: Double, y: Double, z: Double, stack: ItemStack) {
        val entity = ItemEntity(level, x, y + 0.35, z, stack)
        entity.setDefaultPickUpDelay()
        level.addFreshEntity(entity)
    }

    private fun markCarrierCardsDropped(
        extraction: ExtractionMatchState,
        carrierUuid: String,
    ): Map<String, ExtractionDeathCardState> {
        return extraction.deathCards
            .filterValues { it.status == ExtractionDeathCardStatus.CARRIED && it.carrierUuid == carrierUuid }
            .mapValues { (deathId, card) ->
                logger.info("[SVOEX] Death card dropped by carrier deathId=$deathId carrier=$carrierUuid")
                card.copy(status = ExtractionDeathCardStatus.DROPPED, carrierUuid = null)
            }
    }

    private fun dropCarriedDogTagsFromInventory(player: ServerPlayer) {
        for (slot in 0 until player.inventory.containerSize) {
            val stack = player.inventory.getItem(slot)
            if (stack.item != SvoGameMod.Companion.Items.DOG_TAG.get()) continue
            val copy = stack.copy()
            player.inventory.setItem(slot, ItemStack.EMPTY)
            dropDogTag(player.serverLevel(), player.x, player.y, player.z, copy)
        }
    }

    fun handleExtractionDogTagPickup(player: ServerPlayer, stack: ItemStack): Boolean {
        val extraction = (state as? GameServerState.InGame)?.extractionState ?: return true
        if (stack.item != SvoGameMod.Companion.Items.DOG_TAG.get()) return true
        if (isDogTagFromAnotherMatch(stack)) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag belongs to another operation."))
            logger.info("[SVOEX] Dog tag pickup rejected reason=another_match player=${player.uuid}")
            return false
        }
        val playerStatus = extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (playerStatus != ExtractionPlayerStatus.ALIVE) {
            player.sendSystemMessage(Component.literal("[SVOEX] Eliminated players cannot pick up dog tags."))
            logger.info("[SVOEX] Dog tag pickup rejected reason=player_not_alive player=${player.uuid} status=$playerStatus")
            return false
        }
        val deathId = stack.tag?.getString("svoexDeathId")?.ifBlank { null } ?: return true
        val card = effectiveDogTagCardForPickup(extraction, deathId)
        if (card.status == ExtractionDeathCardStatus.CONFIRMED || card.status == ExtractionDeathCardStatus.REVIVED) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is already resolved."))
            logger.info("[SVOEX] Dog tag pickup rejected reason=resolved deathId=$deathId player=${player.uuid}")
            return false
        }
        if (card.status == ExtractionDeathCardStatus.CARRIED && card.carrierUuid != null && card.carrierUuid != player.uuid.toString()) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is already carried by another player."))
            logger.info("[SVOEX] Dog tag pickup rejected reason=carried_by_other deathId=$deathId player=${player.uuid} carrier=${card.carrierUuid}")
            return false
        }
        updateExtractionState { current ->
            current.copy(
                deathCards = current.deathCards + (deathId to card.copy(
                    status = ExtractionDeathCardStatus.CARRIED,
                    carrierUuid = player.uuid.toString(),
                ))
            )
        }
        logger.info("[SVOEX] Death card picked up deathId=$deathId carrier=${player.uuid}")
        return true
    }

    private fun effectiveDogTagCardForPickup(
        extraction: ExtractionMatchState,
        deathId: String,
    ): ExtractionDeathCardState {
        val card = extraction.deathCards[deathId] ?: return ExtractionDeathCardState(
            deathId = deathId,
            kind = "unknown",
            reviveable = false,
        )
        if (card.status != ExtractionDeathCardStatus.CARRIED || card.carrierUuid == null) return card
        if (isDeathCardLockedByActiveChannel(deathId)) return card
        if (isDeathCardPresentInCarrierInventory(card)) return card

        val dropped = card.copy(status = ExtractionDeathCardStatus.DROPPED, carrierUuid = null)
        updateExtractionState { current ->
            current.copy(deathCards = current.deathCards + (deathId to dropped))
        }
        logger.info("[SVOEX] Death card stale carrier cleared deathId=$deathId previousCarrier=${card.carrierUuid}")
        return dropped
    }

    private fun isDeathCardLockedByActiveChannel(deathId: String): Boolean {
        return extractionChannels.values.any { channel -> channel.deathId == deathId }
    }

    private fun isDeathCardPresentInCarrierInventory(card: ExtractionDeathCardState): Boolean {
        val carrierUuid = card.carrierUuid
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return false
        val carrier = server.playerList.getPlayer(carrierUuid) ?: return false
        for (slot in 0 until carrier.inventory.containerSize) {
            val stack = carrier.inventory.getItem(slot)
            if (stack.item != SvoGameMod.Companion.Items.DOG_TAG.get()) continue
            if (stack.tag?.getString("svoexDeathId") == card.deathId) return true
        }
        return false
    }

    fun handleExtractionPoiUse(
        player: ServerPlayer,
        blockEntity: ExtractionPoiBlockEntity,
        poiType: ExtractionPoiType,
        hand: InteractionHand,
    ): Boolean {
        val current = state as? GameServerState.InGame
        if (current?.extractionState == null) {
            player.sendSystemMessage(Component.literal("[SVOEX] This terminal works only during an extraction match."))
            logger.info("[SVOEX] POI interaction rejected reason=no_active_extraction poiId=${blockEntity.poiId} type=${poiType.id} player=${player.uuid}")
            return true
        }
        val playerStatus = current.extractionState.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (playerStatus != ExtractionPlayerStatus.ALIVE) {
            player.sendSystemMessage(Component.literal("[SVOEX] Eliminated players cannot use extraction terminals."))
            logger.info("[SVOEX] POI interaction rejected reason=player_not_alive status=$playerStatus poiId=${blockEntity.poiId} type=${poiType.id} player=${player.uuid}")
            return true
        }
        val stack = dogTagStackForInteraction(player, hand)
        if (stack.item != SvoGameMod.Companion.Items.DOG_TAG.get()) {
            player.sendSystemMessage(Component.literal("[SVOEX] Hold a dog tag to use this terminal."))
            logger.info("[SVOEX] POI interaction rejected reason=missing_dog_tag poiId=${blockEntity.poiId} type=${poiType.id} player=${player.uuid}")
            return true
        }
        if (isDogTagFromAnotherMatch(stack)) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag belongs to another operation."))
            logger.info("[SVOEX] Invalid death card rejected reason=another_match player=${player.uuid}")
            return true
        }
        return when (poiType) {
            ExtractionPoiType.REVIVE_BEACON -> handleReviveBeaconUse(player, stack, blockEntity)
            ExtractionPoiType.BOUNTY_TERMINAL -> handleBountyTerminalUse(player, stack, blockEntity)
            else -> false
        }
    }

    private fun dogTagStackForInteraction(player: ServerPlayer, hand: InteractionHand): ItemStack {
        val selected = player.getItemInHand(hand)
        if (selected.item == SvoGameMod.Companion.Items.DOG_TAG.get()) return selected
        val otherHand = if (hand == InteractionHand.MAIN_HAND) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND
        val other = player.getItemInHand(otherHand)
        return if (other.item == SvoGameMod.Companion.Items.DOG_TAG.get()) other else selected
    }

    private fun isDogTagFromAnotherMatch(stack: ItemStack): Boolean {
        val currentGameId = (state as? GameServerState.InGame)?.game?.gameId?.toString() ?: return false
        val tagMatchId = stack.tag?.getString("svoexMatchId")?.ifBlank { null } ?: return false
        return tagMatchId != currentGameId
    }

    private fun handleReviveBeaconUse(player: ServerPlayer, stack: ItemStack, blockEntity: ExtractionPoiBlockEntity): Boolean {
        val current = state as? GameServerState.InGame ?: return true
        val extraction = current.extractionState ?: return true
        val deathId = stack.tag?.getString("svoexDeathId")?.ifBlank { null }
        logger.info("[SVOEX] Revive requested poiId=${blockEntity.poiId} player=${player.uuid} deathId=${deathId ?: "-"}")
        if (!isReviveAllowedInPhase(extraction.phase)) {
            player.sendSystemMessage(Component.literal("[SVOEX] Revive is unavailable during ${extraction.phase}."))
            logger.info("[SVOEX] Revive rejected reason=phase_closed phase=${extraction.phase} poiId=${blockEntity.poiId} player=${player.uuid}")
            return true
        }
        val card = deathId?.let { extraction.deathCards[it] }
        if (card == null || !card.reviveable || card.status != ExtractionDeathCardStatus.DROPPED && card.status != ExtractionDeathCardStatus.CARRIED) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag cannot revive a player."))
            logger.info("[SVOEX] Revive rejected reason=confirmed deathId=${deathId ?: "-"}")
            return true
        }
        val actorSquad = findExtractionSquadId(player.uuid, extraction)
        if (actorSquad == null || actorSquad != card.ownerSquadId) {
            player.sendSystemMessage(Component.literal("[SVOEX] Only squadmates can revive this tag."))
            logger.info("[SVOEX] Revive rejected reason=enemy_card deathId=${card.deathId} actor=${player.uuid}")
            return true
        }
        val ownerUuid = card.ownerPlayerUuid?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val owner = ownerUuid?.let { server.playerList.getPlayer(it) }
        if (owner == null) {
            player.sendSystemMessage(Component.literal("[SVOEX] Revived player must be online."))
            logger.info("[SVOEX] Revive rejected reason=offline deathId=${card.deathId}")
            return true
        }
        val ownerStatus = extraction.playerStatuses[owner.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (ownerStatus != ExtractionPlayerStatus.DOWN && ownerStatus != ExtractionPlayerStatus.OFFLINE) {
            player.sendSystemMessage(Component.literal("[SVOEX] This player cannot be revived from state $ownerStatus."))
            logger.info("[SVOEX] Revive rejected reason=invalid_owner_state deathId=${card.deathId} owner=${owner.uuid} status=$ownerStatus")
            return true
        }

        return startExtractionChannel(
            action = ExtractionChannelAction.REVIVE,
            player = player,
            stack = stack,
            card = card,
            actorSquad = actorSquad,
            ownerUuid = owner.uuid,
            blockEntity = blockEntity,
        )
    }

    private fun handleBountyTerminalUse(player: ServerPlayer, stack: ItemStack, blockEntity: ExtractionPoiBlockEntity): Boolean {
        val extraction = (state as? GameServerState.InGame)?.extractionState ?: return true
        val deathId = stack.tag?.getString("svoexDeathId")?.ifBlank { null }
        logger.info("[SVOEX] Bounty requested poiId=${blockEntity.poiId} player=${player.uuid} deathId=${deathId ?: "-"}")
        val nbtOwnerSquad = stack.tag?.getString("svoexOwnerSquadId")?.ifBlank { null }
        val nbtOwnerUuid = stack.tag?.getString("svoexOwnerPlayerUuid")?.ifBlank { null }
        val nbtKind = stack.tag?.getString("svoexKind")?.ifBlank { null } ?: "unknown"
        val nbtScore = stack.tag?.getInt("svoexScoreValue")?.takeIf { it > 0 } ?: 1
        val card = deathId?.let { extraction.deathCards[it] }
            ?: ExtractionDeathCardState(
                deathId = deathId ?: UUID.randomUUID().toString(),
                ownerPlayerUuid = nbtOwnerUuid,
                ownerSquadId = nbtOwnerSquad,
                kind = nbtKind,
                scoreValue = nbtScore,
                reviveable = false,
            )
        if (card.status == ExtractionDeathCardStatus.CONFIRMED || card.status == ExtractionDeathCardStatus.REVIVED) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is already resolved."))
            logger.info("[SVOEX] Invalid death card rejected reason=resolved deathId=${card.deathId}")
            return true
        }
        val actorSquad = findExtractionSquadId(player.uuid, extraction)
        if (actorSquad == null) {
            player.sendSystemMessage(Component.literal("[SVOEX] Only squad members can confirm bounties."))
            return true
        }
        if (card.ownerSquadId != null && card.ownerSquadId == actorSquad) {
            player.sendSystemMessage(Component.literal("[SVOEX] Allied dog tags cannot be confirmed for bounty."))
            logger.info("[SVOEX] Bounty rejected reason=ally_card deathId=${card.deathId} actor=${player.uuid}")
            return true
        }

        val ownerUuid = card.ownerPlayerUuid?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        return startExtractionChannel(
            action = ExtractionChannelAction.BOUNTY,
            player = player,
            stack = stack,
            card = card,
            actorSquad = actorSquad,
            ownerUuid = ownerUuid,
            blockEntity = blockEntity,
        )
    }

    private fun findExtractionSquadId(playerUuid: UUID, extractionState: ExtractionMatchState): String? {
        return extractionState.roster.sides
            .firstOrNull { side -> side.players.any { it.uuid == playerUuid } }
            ?.let { side -> side.squadId ?: side.id }
    }

    fun teleportPlayerToSpawn(player: ServerPlayer) {
        val game = getOngoingGameOrNull() ?: return
        val extractionState = (state as? GameServerState.InGame)?.extractionState
        if (extractionState != null) {
            teleportExtractionPlayerToSpawn(player, extractionState, game)
            return
        }
        val team = teams.getPlayerTeam(player) ?: return
        val spawnPos = when (team) {
            SvoTeam.Attack -> game.mapInfo.attackRespawn
            SvoTeam.Defense -> game.mapInfo.defenseRespawn
            SvoTeam.Spectators -> toCoordinates(server.overworld(), server.overworld().sharedSpawnPos)
        }
        val level = server.overworld() // TODO: support multiple dimensions
        player.teleportTo(
            level,
            spawnPos.x.toDouble() + 0.5,
            spawnPos.y.toDouble() + 0.5,
            spawnPos.z.toDouble() + 0.5,
            player.yRot,
            player.xRot
        )
    }

    fun shouldTeleportPlayerToSpawn(player: ServerPlayer): Boolean {
        val extractionState = (state as? GameServerState.InGame)?.extractionState ?: return true
        if (!isExtractionSquadParticipant(player.uuid, extractionState)) return false
        val status = extractionState.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        return status == ExtractionPlayerStatus.ALIVE
    }

    fun shouldCancelExtractionSpectatorInteraction(player: ServerPlayer): Boolean {
        val extractionState = (state as? GameServerState.InGame)?.extractionState ?: return false
        if (!isExtractionSquadParticipant(player.uuid, extractionState)) return false
        val status = extractionState.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        return status != ExtractionPlayerStatus.ALIVE
    }

    fun shouldCancelExtractionSpectatorTeleport(player: ServerPlayer): Boolean {
        if (server.playerList.isOp(player.gameProfile)) return false
        return shouldCancelExtractionSpectatorInteraction(player)
    }

    fun switchExtractionSpectatorTarget(player: ServerPlayer, direction: Int): Boolean {
        val extractionState = (state as? GameServerState.InGame)?.extractionState ?: return false
        if (!isExtractionSquadParticipant(player.uuid, extractionState)) return false

        val status = extractionState.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (status == ExtractionPlayerStatus.ALIVE) return false

        val squadId = findExtractionSquadId(player.uuid, extractionState) ?: return false
        val targets = livingOnlinePlayersInSquad(squadId, extractionState)
            .filter { it.uuid != player.uuid }
            .sortedWith(compareBy<ServerPlayer> { it.uuid.toString() })
        if (targets.isEmpty()) {
            player.setCamera(player)
            extractionSpectatorTargets.remove(player.uuid)
            player.sendSystemMessage(Component.literal("[SVOEX] No alive squadmate to spectate."))
            return true
        }

        val currentIndex = targets.indexOfFirst { it.uuid == extractionSpectatorTargets[player.uuid] }
        val step = if (direction >= 0) 1 else -1
        val nextIndex = if (currentIndex < 0) {
            if (step > 0) 0 else targets.lastIndex
        } else {
            Math.floorMod(currentIndex + step, targets.size)
        }
        val target = targets[nextIndex]
        extractionSpectatorTargets[player.uuid] = target.uuid
        player.setGameMode(GameType.SPECTATOR)
        player.setCamera(target)
        player.displayClientMessage(Component.literal("[SVOEX] Spectating squadmate ${target.scoreboardName}."), true)
        logger.info("[SVOEX] Spectator camera switched player=${player.uuid} target=${target.uuid} direction=$direction")
        return true
    }

    private fun teleportExtractionPlayerToSpawn(
        player: ServerPlayer,
        extractionState: ExtractionMatchState,
        game: OngoingGame,
    ) {
        val sideIndex = extractionState.roster.sides.indexOfFirst { side ->
            side.players.any { it.uuid == player.uuid }
        }.coerceAtLeast(0)
        val side = extractionState.roster.sides.getOrNull(sideIndex)
        val squadId = side?.let { it.squadId ?: it.id }
        val playerIndexInSide = side?.players?.indexOfFirst { it.uuid == player.uuid }?.coerceAtLeast(0) ?: 0

        val existingSquadmate = if (squadId != null) {
            livingOnlinePlayersInSquad(squadId, extractionState)
                .filter { it.uuid != player.uuid }
                .minByOrNull { it.distanceToSqr(player.x, player.y, player.z) }
        } else {
            null
        }
        if (existingSquadmate != null) {
            val (offsetX, offsetZ) = extractionSpawnOffset(playerIndexInSide)
            player.teleportTo(
                existingSquadmate.serverLevel(),
                existingSquadmate.x + offsetX,
                existingSquadmate.y,
                existingSquadmate.z + offsetZ,
                existingSquadmate.yRot,
                player.xRot,
            )
            logger.info(
                "[SVOEX] Player teleported near living squadmate playerUuid=${player.uuid} squad=$squadId squadmate=${existingSquadmate.uuid} pos=${existingSquadmate.x + offsetX},${existingSquadmate.y},${existingSquadmate.z + offsetZ}"
            )
            return
        }

        val spawnPoi = chooseExtractionSpawnForNewSquad(extractionState, sideIndex, player.uuid)
        val level = server.overworld()
        val spawnX = spawnPoi?.pos?.x?.toDouble()?.plus(0.5) ?: game.mapInfo.attackRespawn.x.toDouble().plus(0.5)
        val spawnY = spawnPoi?.pos?.y?.toDouble()?.plus(1.0) ?: game.mapInfo.attackRespawn.y.toDouble().plus(0.5)
        val spawnZ = spawnPoi?.pos?.z?.toDouble()?.plus(0.5) ?: game.mapInfo.attackRespawn.z.toDouble().plus(0.5)
        val (offsetX, offsetZ) = extractionSpawnOffset(playerIndexInSide)
        val yaw = spawnPoi?.facing?.let { facingToYaw(it) } ?: player.yRot
        player.teleportTo(
            level,
            spawnX + offsetX,
            spawnY,
            spawnZ + offsetZ,
            yaw,
            player.xRot
        )
        logger.info(
            "[SVOEX] Player teleported to extraction spawn playerUuid=${player.uuid} squad=$squadId squadIndex=$sideIndex poiId=${spawnPoi?.id ?: "-"} selection=${if (spawnPoi != null) "farthest_from_alive" else "fallback_mapinfo"}"
        )
    }

    private fun livingOnlinePlayersInSquad(squadId: String, extractionState: ExtractionMatchState): List<ServerPlayer> {
        val side = extractionState.roster.sides.firstOrNull { (it.squadId ?: it.id) == squadId } ?: return emptyList()
        return side.players
            .filter { playerId -> (extractionState.playerStatuses[playerId.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE) == ExtractionPlayerStatus.ALIVE }
            .mapNotNull { playerId -> server.playerList.getPlayer(playerId.uuid) }
    }

    private fun chooseExtractionSpawnForNewSquad(
        extractionState: ExtractionMatchState,
        sideIndex: Int,
        spawningPlayerUuid: UUID,
    ): ExtractionPoiDefinition? {
        val spawnPois = extractionState.mapDefinition
            ?.pois
            ?.filter { it.type == ExtractionMapDefinitionService.RUNTIME_SQUAD_SPAWN }
            ?.sortedBy { it.id }
            ?.takeIf { it.isNotEmpty() }
            ?: return null

        val alivePlayers = server.playerList.players
            .filter { player -> player.uuid != spawningPlayerUuid }
            .filter { player -> (extractionState.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE) == ExtractionPlayerStatus.ALIVE }
        if (alivePlayers.isEmpty()) {
            return spawnPois[sideIndex % spawnPois.size]
        }

        return spawnPois.maxWithOrNull(
            compareBy<ExtractionPoiDefinition> { poi ->
                alivePlayers.minOf { player ->
                    extractionSpawnDistanceSqr(poi, player)
                }
            }.thenBy { poi -> poi.id }
        )
    }

    private fun extractionSpawnDistanceSqr(poi: ExtractionPoiDefinition, player: ServerPlayer): Double {
        val dx = poi.pos.x.toDouble() + 0.5 - player.x
        val dy = poi.pos.y.toDouble() + 1.0 - player.y
        val dz = poi.pos.z.toDouble() + 0.5 - player.z
        return dx * dx + dy * dy + dz * dz
    }

    private fun extractionSpawnOffset(playerIndexInSide: Int): Pair<Double, Double> {
        val ring = playerIndexInSide / 4
        val step = 1.35 + ring * 0.75
        return when (playerIndexInSide % 4) {
            0 -> 0.0 to 0.0
            1 -> step to 0.0
            2 -> 0.0 to step
            else -> step to step
        }
    }

        private fun facingToYaw(facing: String): Float {
        return when (facing.lowercase()) {
            "south" -> 0.0f
            "west" -> 90.0f
            "north" -> 180.0f
            "east" -> -90.0f
            else -> 0.0f
        }
    }

    /**
     * Телепортирует игроков атаки на спавн, если они находятся дальше 20 блоков от attackRespawnZone
     */
    private fun teleportAttackPlayersIfTooFar(game: OngoingGame) {
        val attackRespawnZone = game.mapInfo.attackRespawnZone
        val maxDistance = 20.0

        for (playerId in game.players) {
            val player = server.playerList.getPlayer(playerId.uuid) ?: continue

            if (teams.getPlayerTeam(player) != SvoTeam.Attack) {
                continue
            }

            val playerX = player.x
            val playerY = player.y
            val playerZ = player.z

            // Вычисляем расстояние до ближайшей точки attackRespawnZone
            val closestX = playerX.coerceIn(attackRespawnZone.minX.toDouble(), attackRespawnZone.maxX.toDouble())
            val closestY = playerY.coerceIn(attackRespawnZone.minY.toDouble(), attackRespawnZone.maxY.toDouble())
            val closestZ = playerZ.coerceIn(attackRespawnZone.minZ.toDouble(), attackRespawnZone.maxZ.toDouble())

            val distanceSquared = (playerX - closestX) * (playerX - closestX) +
                                  (playerY - closestY) * (playerY - closestY) +
                                  (playerZ - closestZ) * (playerZ - closestZ)

            if (distanceSquared > maxDistance * maxDistance) {
                logger.info("Attack player ${player.name.string} is too far from attackRespawnZone (distance=${kotlin.math.sqrt(distanceSquared)}). Teleporting to spawn.")
                teleportPlayerToSpawn(player)
            }
        }
    }

    // === New logic for defense flag stand ===
    fun updateDefenseFlagStand(coords: Coordinates?) {
        val st = state
        if (st is GameServerState.InGame) {
            val updated = st.copy(defenseFlagStand = coords)
            logger.info("Updating defense flag stand position: $coords")
            // Сохраняем стейт и перезапускаем таймеры без изменения фазы
            this.state = updated
            network.storeState(updated)
            MinecraftForge.EVENT_BUS.post(FlagStandUpdatedEvent(coords))
        }
    }

    private fun spawnFlagAtDefenseStandIfAvailable() {
        val st = state as? GameServerState.InGame ?: return
        val stand = st.defenseFlagStand ?: run {
            logger.info("Defense flag stand not set — skipping flag spawn")
            return
        }
        val levelKey: ResourceKey<Level> = ResourceLocation.tryParse(stand.dimension)
            ?.let { rl -> ResourceKey.create(Registries.DIMENSION, rl) }
            ?: Level.OVERWORLD
        val serverLevel: ServerLevel = server.getLevel(levelKey) ?: run {
            logger.warn("Dimension ${stand.dimension} not found, falling back to overworld.")
            server.overworld()
        }

        // Проверим, нет ли уже флага рядом со стендом, чтобы не дублировать
        val aabb = AABB(
            stand.x - 2.0, stand.y - 2.0, stand.z - 2.0,
            stand.x + 2.0, stand.y + 4.0, stand.z + 2.0
        )
        val existing = serverLevel.getEntitiesOfClass(FlagEntity::class.java, aabb)
        if (existing.isNotEmpty()) {
            logger.info("Flag already exists near the stand, skipping spawn")
            return
        }

        val entityType: EntityType<FlagEntity> = SvoGameMod.Companion.Entities.FLAG.get()
        val flag: FlagEntity = entityType.create(serverLevel) ?: run {
            logger.error("Failed to create FlagEntity instance")
            return
        }
        val spawnX = stand.x.toDouble() + 0.5
        val spawnY = stand.y.toDouble() + 1.0
        val spawnZ = stand.z.toDouble() + 0.5
        flag.moveTo(spawnX, spawnY, spawnZ, 0f, 0f)
        val added = serverLevel.addFreshEntity(flag)
        logger.info("Flag spawn ${if (added) "succeeded" else "failed"} at ($spawnX, $spawnY, $spawnZ) in ${serverLevel.dimension().location()}")
    }

    // Показ обратного отсчета до конца подготовки через BossBar. Обновляет прогресс и время каждую секунду.
    private suspend fun showPreparationCountdownBossBar(game: OngoingGame, initialRemaining: Duration) {
        val boss = ServerBossEvent(
            Component.translatable("bossbar.preparation.text"),
            BossEvent.BossBarColor.BLUE,
            BossEvent.BossBarOverlay.PROGRESS
        )
        // Сохраняем ссылку, чтобы можно было явно скрыть при необходимости
        prepBoss = boss
        boss.isVisible = true

        val totalMs = initialRemaining.inWholeMilliseconds.coerceAtLeast(1)
        var fiveMinNotified = initialRemaining < 5.minutes
        try {
            while (true) {
                val st = state
                if (st !is GameServerState.InGame || st.game != game || st.phase != GamePhase.Preparation) break

                val now = Clock.System.now()
                val remaining = game.expectedPreparationsEnd - now
                if (!remaining.isPositive()) break

                // Добавляем всех текущих игроков к BossBar (на случай, если кто-то присоединился)
                server.playerList.players.forEach { player ->
                    boss.addPlayer(player)
                }

                // Обновляем прогресс и подпись
                val prog = (remaining.inWholeMilliseconds.toDouble() / totalMs.toDouble())
                    .coerceIn(0.0, 1.0)
                    .toFloat()
                boss.progress = prog
                boss.name = Component.translatable("bossbar.preparation.text_replace", formatDurationMMSS(remaining))

                if (!fiveMinNotified && remaining <= 5.minutes) {
                    notification.notifyFiveMinutesToPreparationEnd()
                    fiveMinNotified = true
                }

                delay(1.seconds)
            }
        } finally {
            // Скрываем/очищаем BossBar при переходе фазы/отмене
            boss.isVisible = false
            server.playerList.players.forEach { player ->
                boss.removePlayer(player)
            }
            if (prepBoss === boss) prepBoss = null
        }
    }

    // Показ обратного отсчета до конца игры через BossBar. Обновляет прогресс и время каждую секунду.
    private suspend fun showGameCountdownBossBar(game: OngoingGame) {
        // Сначала ждём явного перехода в фазу Game. Не показываем BossBar во время подготовки.
        while (true) {
            val stNow = state
            if (stNow !is GameServerState.InGame || stNow.game != game) {
                return
            }
            if (stNow.phase == GamePhase.Game) break
            delay(250)
        }

        val remaining = game.expectedEnd - Clock.System.now()
        if (remaining > 30.minutes) {
            logger.info("Game has more than 30 minutes remaining, not showing BossBar yet")
            return
        }

        // Убедимся, что подготовительный BossBar полностью скрыт (на всякий случай)
        prepBoss?.let { pb ->
            try {
                pb.isVisible = false
                server.playerList.players.forEach { player -> pb.removePlayer(player) }
            } finally {
                if (prepBoss === pb) prepBoss = null
            }
        }

        // На данном этапе мы в фазе Game для нужной игры — создаём BossBar и запускаем отсчёт,
        // который считает прогресс относительно длительности основной фазы (без подготовки).
        val boss = ServerBossEvent(
            Component.translatable("bossbar.game.text"),
            BossEvent.BossBarColor.YELLOW,
            BossEvent.BossBarOverlay.PROGRESS
        )
        gameBoss = boss
        boss.isVisible = true

        val totalDisplayDuration = 30.minutes.inWholeMilliseconds.coerceAtLeast(1)
        var fiveMinNotified = remaining <= 5.minutes
        try {
            while (true) {
                val st = state
                if (st !is GameServerState.InGame || st.game != game || st.phase != GamePhase.Game) break

                val now = Clock.System.now()
                val remainingNow = game.expectedEnd - now
                if (!remainingNow.isPositive()) break

                // Добавляем всех текущих игроков к BossBar
                server.playerList.players.forEach { player ->
                    boss.addPlayer(player)
                }

                // Прогресс от 30 минут (100%) до 0 (0%)
                val prog = (remainingNow.inWholeMilliseconds.toDouble() / totalDisplayDuration.toDouble())
                    .coerceIn(0.0, 1.0)
                    .toFloat()
                boss.progress = prog
                boss.name = Component.translatable("bossbar.game.text_replace", formatDurationMMSS(remainingNow))

                if (!fiveMinNotified && remainingNow <= 5.minutes) {
                    notification.notifyFiveMinutesToGameEnd()
                    fiveMinNotified = true
                }

                delay(1.seconds)
            }
        } finally {
            boss.isVisible = false
            server.playerList.players.forEach { player ->
                boss.removePlayer(player)
            }
            if (gameBoss === boss) gameBoss = null
        }
    }

    private fun startOvertime(game: OngoingGame) {
        val current = state as? GameServerState.InGame ?: return
        logger.info("Starting overtime phase")

        val overtimeStart = Clock.System.now()
        val newState = current.copy(
            phase = GamePhase.Overtime,
            overtimeStartTime = overtimeStart,
            flagDroppedTime = null
        )

        turnState(newState)
        notification.broadcastChat(Component.translatable("overtime.started"))

        // Запускаем боссбар в корутине (turnState уже запустил scheduleJobsForCurrentState)
        scope.launch {showOvertimeBossBar(game)}
    }

    private suspend fun showOvertimeBossBar(game: OngoingGame) {
        val st = state
        if (st !is GameServerState.InGame || st.phase != GamePhase.Overtime) {
            return
        }

        // Скрываем игровой BossBar
        gameBoss?.let { gb ->
            try {
                gb.isVisible = false
                server.playerList.players.forEach { player -> gb.removePlayer(player) }
            } finally {
                if (gameBoss === gb) gameBoss = null
            }
        }

        val boss = ServerBossEvent(
            Component.translatable("bossbar.overtime.text"),
            BossEvent.BossBarColor.RED,
            BossEvent.BossBarOverlay.PROGRESS
        )
        overtimeBoss = boss
        boss.isVisible = true
        boss.progress = 1.0f // Полная шкала, так как время не ограничено

        try {
            while (true) {
                val stateCurrent = state
                if (stateCurrent !is GameServerState.InGame || stateCurrent.game != game || stateCurrent.phase != GamePhase.Overtime) break

                // Добавляем всех текущих игроков к BossBar
                server.playerList.players.forEach { player ->
                    boss.addPlayer(player)
                }

                // Обновляем прогресс и текст в зависимости от состояния флага
                val flagDroppedTime = stateCurrent.flagDroppedTime
                if (flagDroppedTime != null) {
                    // Флаг сброшен - показываем прогресс 10-секундного таймера
                    val timePassed = Clock.System.now() - flagDroppedTime
                    val timeRemaining = GameConstants.FLAG_PICKUP_TIMEOUT - timePassed

                    if (timeRemaining.isPositive()) {
                        // Вычисляем прогресс от 100% к 0%
                        val progress = (timeRemaining.inWholeMilliseconds.toDouble() /
                                       GameConstants.FLAG_PICKUP_TIMEOUT.inWholeMilliseconds.toDouble())
                            .coerceIn(0.0, 1.0)
                            .toFloat()
                        boss.progress = progress
                        boss.name = Component.translatable("bossbar.overtime.text")
                    } else {
                        // Таймер истёк
                        boss.progress = 0.0f
                        boss.name = Component.translatable("bossbar.overtime.time_ended")
                    }
                } else {
                    // Флаг в руках - полная шкала
                    boss.progress = 1.0f
                    boss.name = Component.translatable("bossbar.overtime.text")
                }

                delay(100.milliseconds)
            }
        } finally {
            boss.isVisible = false
            server.playerList.players.forEach { player ->
                boss.removePlayer(player)
            }
            if (overtimeBoss === boss) overtimeBoss = null
        }
    }

    fun onFlagDropped() {
        val st = state as? GameServerState.InGame ?: return
        if (st.phase != GamePhase.Overtime) return
        if (st.flagDroppedTime != null) return // Уже был сброшен

        logger.info("Flag was dropped during overtime. Starting overtime countdown.")
        val nowDropped = Clock.System.now()
        val newState = st.copy(flagDroppedTime = nowDropped)

        // Запускаем таймер на 10 секунд для поднятия флага
        scope.launch {
            delay(GameConstants.FLAG_PICKUP_TIMEOUT)

            val stCurrent = state as? GameServerState.InGame ?: return@launch
            if (stCurrent.phase != GamePhase.Overtime) return@launch
            if (stCurrent.flagDroppedTime == null) return@launch

            // Если флаг не был поднят за 10 секунд, атака проиграла
            val timePassed = Clock.System.now() - stCurrent.flagDroppedTime
            if (timePassed >= GameConstants.FLAG_PICKUP_TIMEOUT) {
                logger.info("Flag was not picked up within 10 seconds. Defense wins.")
                finishGame(SvoTeam.Defense)
            }
        }

        turnState(newState)
    }

    fun onFlagPickedUp() {
        val st = state as? GameServerState.InGame ?: return
        if (st.phase != GamePhase.Overtime) return

        logger.info("Flag was picked up during overtime. Resetting timeout.")
        val newState = st.copy(flagDroppedTime = null)
        turnState(newState)
    }

    fun onFlagDelivered() {
        val st = state as? GameServerState.InGame ?: return
        if (st.phase != GamePhase.Overtime) return

        logger.info("Flag was delivered to defense stand during overtime. Attack wins!")
        finishGame(SvoTeam.Attack)
    }

    private fun isFlagCarriedByAttackTeam(): Boolean {
        val st = state as? GameServerState.InGame ?: return false

        // Проверяем у каждого игрока атаки есть ли флаг
        for (attackPlayer in st.game.attackTeam) {
            val serverPlayer = server.playerList.getPlayer(attackPlayer.uuid) ?: continue
            if (FlagUtils.isCarryingFlag(serverPlayer)) {
                return true
            }
        }

        return false
    }

    private fun formatDurationMMSS(d: Duration): String {
        val totalSeconds = d.inWholeSeconds.coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%d:%02d".format(minutes, seconds)
    }

    companion object {
        const val EXTRACTION_SQUAD_SPECTATOR_TAG = "svoex_squad_spectator"
        private const val LOCAL_MAP_RADIUS = 256L

        private var instance: GameController? = null
        private const val SUPERB_WARFARE_VEHICLE_PACKAGE = "com.atsuishio.superbwarfare.entity.vehicle."
        private const val DOG_TAG_OFFLINE_CUSTOM_MODEL_DATA = 1100
        private const val DOG_TAG_SQUAD_WIPE_CUSTOM_MODEL_DATA = 1200
        private const val DOG_TAG_UNKNOWN_CUSTOM_MODEL_DATA = 1300

        fun getInstance(): GameController? {
            return instance
        }
    }
}
