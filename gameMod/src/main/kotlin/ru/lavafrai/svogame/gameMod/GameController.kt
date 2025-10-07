package ru.lavafrai.svogame.gameMod

import com.mojang.logging.LogUtils
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch
import net.minecraft.server.MinecraftServer
import net.minecraftforge.common.MinecraftForge
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.context.startKoin
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import ru.lavafrai.svogame.gameMod.di.gameModule
import ru.lavafrai.svogame.gameMod.network.redis.RedisConnector
import ru.lavafrai.svogame.gameMod.network.redis.RedisIncomingEvent
import ru.lavafrai.svogame.gameMod.restarter.ServerRestarter
import ru.lavafrai.svogame.shared.models.MapId


class GameController(
    val mod: SvoGameMod,
    val server: MinecraftServer,
): KoinComponent {
    private val logger = LogUtils.getLogger();
    private val scope = mod.gameModScope
    private val restarter by inject<ServerRestarter>()
    private val config by inject<ServerConfig>()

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
    }

    fun onWipeRequest(map: MapId) {
        restarter.requestRestart()
    }
}
