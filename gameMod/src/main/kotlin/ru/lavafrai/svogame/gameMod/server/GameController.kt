package ru.lavafrai.svogame.gameMod.server

import com.mojang.logging.LogUtils
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import models.MapInfoResult
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.common.MinecraftForge
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.context.startKoin
import ru.lavafrai.svogame.gameMod.NotificationManager
import ru.lavafrai.svogame.gameMod.SvoGameMod
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import ru.lavafrai.svogame.gameMod.data.GameConstants
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.data.TeamManager
import ru.lavafrai.svogame.gameMod.di.gameModule
import ru.lavafrai.svogame.gameMod.network.redis.RedisConnector
import ru.lavafrai.svogame.gameMod.network.redis.RedisIncomingEvent
import ru.lavafrai.svogame.gameMod.restarter.ServerRestarter
import ru.lavafrai.svogame.gameMod.startup.StartupConnector
import ru.lavafrai.svogame.gameMod.util.randomOne
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import kotlin.time.Clock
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

        val state = redis.loadStateOrNull()
        logger.info("Loaded saved state: $state")
        when (state) {
            is GameServerState.AwaitingWipe -> {
                logger.info("Server was awaiting pregame wipe response. Requesting wipe and restarting.")
                redis.respondWipeCompleted()
                turnState(GameServerState.Idle)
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

    private fun turnState(state: GameServerState) {
        this.state = state
        if (state is GameServerState.Idle) redis.clearState()
        else redis.storeState(state)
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
        turnState(GameServerState.InGame(ongoingGame))
        scope.launch {
            delay(3600.seconds)
            finishGame(SvoTeam.Attack)
        }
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

    companion object {
        private var instance: GameController? = null

        fun getInstance(): GameController? {
            return instance
        }
    }
}