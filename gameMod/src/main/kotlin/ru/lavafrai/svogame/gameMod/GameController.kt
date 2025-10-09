package ru.lavafrai.svogame.gameMod

import com.mojang.logging.LogUtils
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.minecraft.server.MinecraftServer
import net.minecraftforge.common.MinecraftForge
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.context.startKoin
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import ru.lavafrai.svogame.gameMod.data.GameConstants
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.di.gameModule
import ru.lavafrai.svogame.gameMod.network.redis.RedisConnector
import ru.lavafrai.svogame.gameMod.network.redis.RedisIncomingEvent
import ru.lavafrai.svogame.gameMod.restarter.ServerRestarter
import ru.lavafrai.svogame.gameMod.startup.StartupConnector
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
    private val logger = LogUtils.getLogger();
    private val scope = mod.gameModScope
    private val restarter by inject<ServerRestarter>()
    private val startup by inject<StartupConnector>()
    private val config by inject<ServerConfig>()
    private val redis by inject<RedisConnector>()
    lateinit var state: GameServerState

    init {
        startKoin {
            modules(gameModule(server))
        }

        logger.info("[${SvoGameMod.MOD_ID}] GameController initialized")
        MinecraftForge.EVENT_BUS.register(this)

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
        val ongoingGame = OngoingGame(
            startTime = now,
            players = request.players,
            attackTeam = request.attackTeam,
            defenseTeam = request.defenseTeam,
            spectatorTeam = request.spectatorTeam,
            expectedEnd = now + GameConstants.TOTAL_GAME_DURATION,
            expectedPreparationsEnd = now + GameConstants.PREPARATIONS_PHASE_DURATION,
        )
        redis.respondGamePrepared(success = true, message = null, ongoingGame = ongoingGame)
        turnState(GameServerState.InGame(ongoingGame))
        scope.launch {
            delay(30.seconds)
            finishGame(SvoTeam.Attack)
        }
    }

    fun finishGame(wonTeam: SvoTeam?) {
        if (state !is GameServerState.InGame) {
            logger.warn("Cannot finish game while not in InGame state, current state: $state")
            return
        }
        val game = (state as GameServerState.InGame).game
        logger.info("Finishing game, won team: $wonTeam")
        turnState(GameServerState.Idle)
        redis.respondGameFinished(wonTeam, game)
    }
}
