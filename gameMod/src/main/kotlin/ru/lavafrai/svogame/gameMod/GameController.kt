package ru.lavafrai.svogame.gameMod

import com.mojang.logging.LogUtils
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.minecraft.server.MinecraftServer
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.event.server.ServerStartingEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.context.startKoin
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import ru.lavafrai.svogame.gameMod.di.gameModule
import ru.lavafrai.svogame.gameMod.network.redis.RedisConnector
import ru.lavafrai.svogame.gameMod.network.redis.RedisIncomingEvent
import ru.lavafrai.svogame.gameMod.restarter.ServerRestarter
import ru.lavafrai.svogame.gameMod.startup.StartupConnector
import ru.lavafrai.svogame.gameMod.util.SavedState
import ru.lavafrai.svogame.shared.models.MapId
import kotlin.getValue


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
                    is RedisIncomingEvent.WipeRequest -> { onWipeRequest(event.event.map) }
                }
            }
        }

        onServerStarting()
    }

    fun onServerStarting() {
        logger.info("Server starting event received")

        val state = redis.loadStateOrNull()
        if (state != null) {
            logger.info("Loaded saved state: $state")
            if (state.awaitingPregameWipeResponse) {
                logger.info("Server was awaiting pregame wipe response. Requesting wipe and restarting.")
                redis.respondWipeCompleted()
            }
            redis.clearState()
        } else {
            logger.info("No saved state found. Normal startup.")
        }
    }

    fun onWipeRequest(map: MapId) {
        logger.info("Received wipe request for map $map")
        val state = SavedState(
            awaitingPregameWipeResponse = true,
        )
        startup.requestWipe(map)
        redis.storeState(state)
        restarter.requestRestart()
    }
}
