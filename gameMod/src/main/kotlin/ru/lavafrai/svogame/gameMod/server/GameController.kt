package ru.lavafrai.svogame.gameMod.server

import com.mojang.logging.LogUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.minecraftforge.common.MinecraftForge
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.context.startKoin
import ru.lavafrai.svogame.gameMod.NotificationManager
import ru.lavafrai.svogame.gameMod.SvoGameMod
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import ru.lavafrai.svogame.gameMod.data.GameConstants
import ru.lavafrai.svogame.gameMod.data.GamePhase
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.data.TeamManager
import ru.lavafrai.svogame.gameMod.di.gameModule
import ru.lavafrai.svogame.gameMod.mc.entity.FlagEntity
import ru.lavafrai.svogame.gameMod.network.redis.RedisConnector
import ru.lavafrai.svogame.gameMod.network.redis.RedisIncomingEvent
import ru.lavafrai.svogame.gameMod.restarter.ServerRestarter
import ru.lavafrai.svogame.gameMod.startup.StartupConnector
import ru.lavafrai.svogame.gameMod.util.randomOne
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class GameController(
    val mod: SvoGameMod,
    val server: MinecraftServer,
): KoinComponent {
    private val logger = LogUtils.getLogger()
    private val scope = mod.gameModScope
    private val restarter by inject<ServerRestarter>()
    private val startup by inject<StartupConnector>()
    private val config by inject<ServerConfig>()
    private val redis by inject<RedisConnector>()
    lateinit var state: GameServerState
    val teams = TeamManager(server)
    val notification by inject<NotificationManager>()

    private var phaseJob: Job? = null
    private var endJob: Job? = null

    init {
        instance = this

        startKoin {
            modules(gameModule(this@GameController, server))
        }

        logger.info("[${SvoGameMod.Companion.MOD_ID}] GameController initialized")
        MinecraftForge.EVENT_BUS.register(this)
        MinecraftForge.EVENT_BUS.register(ServerGameListener(this))

        scope.launch {
            val redisConnector by inject<RedisConnector>()
            redisConnector.events.consumeEach { event ->
                when (event) {
                    is RedisIncomingEvent.WipeRequest -> { onWipeRequest(event.request) }
                    is RedisIncomingEvent.PrepareGame -> { onPrepareGame(event.request) }
                }
            }
        }

        onServerStarting()
    }

    fun onServerStarting() {
        logger.info("Server starting event received")

        val loadedState = redis.loadStateOrNull()
        this.state = loadedState
        logger.info("Loaded saved state: $loadedState")
        when (loadedState) {
            is GameServerState.AwaitingWipe -> {
                logger.info("Server was awaiting pregame wipe response. Requesting wipe and restarting.")
                redis.respondWipeCompleted()
                turnState(GameServerState.Idle)
            }
            is GameServerState.InGame -> {
                // Re-arm timers according to the saved game timeline
                scheduleJobsForCurrentState()
            }
            else -> {}
        }
    }

    fun onWipeRequest(request: PregameWipeRequest) {
        logger.info("Received wipe request $request")
        startup.requestWipe(request.map)
        turnState(GameServerState.AwaitingWipe(request.map))
        restarter.requestRestart()
    }

    fun onPrepareGame(request: PrepareGameRequest) {
        logger.info("Received prepare game request: $request")
        if (state !is GameServerState.Idle) {
            logger.warn("Cannot prepare game while not in Idle state, current state: $state")
            redis.respondGamePrepared(success = false, message = "Server is not in Idle state", ongoingGame = null)
            return
        }
        val now = Clock.System.now()
        val mapInfo = startup.loadMapInfo()
        if (mapInfo !is MapInfoResult.Success) {
            logger.warn("Cannot prepare game, map info load failed: $mapInfo")
            redis.respondGamePrepared(success = false, message = "Map info load failed: ${(mapInfo as MapInfoResult.Error).errorMessage}", ongoingGame = null)
            return
        }
        val ongoingGame = OngoingGame(
            startTime = now,
            players = request.players,
            attackTeam = request.attackTeam,
            defenseTeam = request.defenseTeam,
            spectatorTeam = request.spectatorTeam,
            expectedEnd = now + GameConstants.TOTAL_GAME_DURATION,
            expectedPreparationsEnd = now + GameConstants.PREPARATIONS_PHASE_DURATION,
            mapInfo = mapInfo,
        )
        redis.respondGamePrepared(success = true, message = null, ongoingGame = ongoingGame)
        prepareWorld()
        // Start the game in Preparation phase by default
        turnState(GameServerState.InGame(ongoingGame, GamePhase.Preparation))
    }

    private fun beginGameOrTechnicalDefeat(game: OngoingGame) {
        val st = state as? GameServerState.InGame
        val stand = st?.defenseFlagStand
        if (stand == null) {
            logger.warn("Defense flag stand is not placed by game start — awarding technical victory to Attack.")
            finishGame(SvoTeam.Attack)
            return
        }
        // Переходим в фазу Game. Спавн флага произойдет один раз внутри turnState -> spawnFlagAtDefenseStandIfAvailable
        turnState(GameServerState.InGame(game, GamePhase.Game, stand))
        notification.notifyGameStarted()
    }

    private fun turnState(state: GameServerState) {
        logger.info("Transitioning to state: $state")
        this.state = state
        if (state is GameServerState.Idle) redis.clearState()
        else redis.storeState(state)

        cancelTimers()
        scheduleJobsForCurrentState()

        // Если вошли в фазу Game — спавним флаг на стенде (если он задан и флаг ещё не в мире)
        if (state is GameServerState.InGame && state.phase == GamePhase.Game) {
            spawnFlagAtDefenseStandIfAvailable()
        }
    }

    private fun scheduleJobsForCurrentState() {
        val current = state
        if (current !is GameServerState.InGame) return

        val now = Clock.System.now()
        val game = current.game

        // Phase switch handling
        if (now >= game.expectedPreparationsEnd && current.phase != GamePhase.Game) {
            logger.info("Preparation phase is over. Switching to Game phase.")
            beginGameOrTechnicalDefeat(game)
            return
        }
        if (current.phase == GamePhase.Preparation) {
            val untilPrepEnd: Duration = game.expectedPreparationsEnd - now
            if (untilPrepEnd.isPositive()) {
                logger.info("Scheduling preparation phase end in $untilPrepEnd")
                phaseJob = scope.launch {
                    if (untilPrepEnd >= 5.minutes) {
                        delay(untilPrepEnd - 5.minutes)
                        notification.notifyFiveMinutesToPreparationEnd()
                    }
                    delay(5.minutes)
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

        // Auto-finish handling
        val untilEnd: Duration = game.expectedEnd - now
        if (untilEnd.isPositive()) {
            logger.info("Scheduling game end in $untilEnd")
            endJob = scope.launch {
                delay(untilEnd)
                val st = state
                if (st is GameServerState.InGame && st.game == game) {
                    logger.info("Game time exceeded. Auto-finishing with Defense victory.")
                    finishGame(SvoTeam.Defense)
                    notification.notifyDefenseWinByTimeout()
                }
            }
        } else {
            logger.info("Game end time already exceeded at startup. Auto-finishing with Defense victory immediately.")
            finishGame(SvoTeam.Defense)
            notification.notifyDefenseWinByTimeout()
        }
    }

    private fun cancelTimers() {
        logger.info("Cancelling existing phase and end timers")
        phaseJob?.cancel()
        phaseJob = null
        endJob?.cancel()
        endJob = null
    }

    private fun prepareWorld() {
        teams.prepareTeams()
    }

    fun preparePlayer(player: ServerPlayer) {
        player.heal(20.0f)
        player.foodData.foodLevel = 20
        player.removeAllEffects()
        addPlayerToTeamIfRequired(player)
    }

    private fun addPlayerToTeamIfRequired(player: ServerPlayer) {
        if (teams.getPlayerTeam(player) != null) return
        val game = getOngoingGameOrNull() ?: return
        when {
            game.attackTeam.any { it.javaUuid == player.uuid } -> teams.addPlayerToTeam(player, SvoTeam.Attack)
            game.defenseTeam.any { it.javaUuid == player.uuid } -> teams.addPlayerToTeam(player, SvoTeam.Defense)
            game.spectatorTeam.any { it.javaUuid == player.uuid } -> teams.addPlayerToTeam(player, SvoTeam.Spectators)
            else -> teams.addPlayerToTeam(player, SvoTeam.Spectators)
        }
    }

    fun finishGame(wonTeam: SvoTeam?) {
        server.playerList.players.forEach {
            it.sendSystemMessage(
                if (wonTeam != null) {
                    when (wonTeam) {
                        SvoTeam.Attack -> notification.createTeamVictoryMessage(SvoTeam.Attack)
                        SvoTeam.Defense -> notification.createTeamVictoryMessage(SvoTeam.Defense)
                        SvoTeam.Spectators -> notification.createGenericMessage("Spectators cannot win")
                    }
                } else {
                    notification.createGenericMessage("Game ended in a draw")
                }
            )
        }
        if (state !is GameServerState.InGame) {
            logger.warn("Cannot finish game while not in InGame state, current state: $state")
            return
        }
        val game = (state as GameServerState.InGame).game
        logger.info("Finishing game, won team: $wonTeam")
        turnState(GameServerState.Idle)
        runBlocking {
            delay(10.seconds)
        }
        redis.respondGameFinished(wonTeam, game)
    }

    fun getOngoingGameOrNull(): OngoingGame? {
        return (state as? GameServerState.InGame)?.game
    }

    fun teleportPlayerToSpawn(player: ServerPlayer) {
        val game = getOngoingGameOrNull() ?: return
        val team = teams.getPlayerTeam(player) ?: return
        val spawnPos = when (team) {
            SvoTeam.Attack -> game.mapInfo.attackRespawn
            SvoTeam.Defense -> game.mapInfo.defenseRespawn
            SvoTeam.Spectators -> randomOne(game.mapInfo.defenseRespawn, game.mapInfo.defenseRespawn)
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

    // === New logic for defense flag stand ===
    fun updateDefenseFlagStand(coords: Coordinates?) {
        val st = state
        if (st is GameServerState.InGame) {
            val updated = st.copy(defenseFlagStand = coords)
            logger.info("Updating defense flag stand position: $coords")
            // Сохраняем стейт и перезапускаем таймеры без изменения фазы
            this.state = updated
            redis.storeState(updated)
        }
    }

    private fun spawnFlagAtDefenseStandIfAvailable() {
        val st = state as? GameServerState.InGame ?: return
        val stand = st.defenseFlagStand ?: run {
            logger.info("Defense flag stand not set — skipping flag spawn")
            return
        }
        val levelKey: ResourceKey<Level> = ResourceKey.create(Registries.DIMENSION, ResourceLocation(stand.dimension))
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

    companion object {
        private var instance: GameController? = null

        fun getInstance(): GameController? {
            return instance
        }
    }
}