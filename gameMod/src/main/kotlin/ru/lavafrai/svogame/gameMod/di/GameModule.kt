package ru.lavafrai.svogame.gameMod.di

import com.mojang.logging.LogUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import net.minecraft.server.MinecraftServer
import org.koin.dsl.module
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.NotificationManager
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import ru.lavafrai.svogame.gameMod.config.loadConfig
import ru.lavafrai.svogame.gameMod.network.NetworkConnector
import ru.lavafrai.svogame.gameMod.network.redis.RedisConnector
import ru.lavafrai.svogame.gameMod.network.test.TestNetworkConnector
import ru.lavafrai.svogame.gameMod.mode.EventServerCapabilitiesPublisher
import ru.lavafrai.svogame.gameMod.restarter.NaiveServerRestarter
import ru.lavafrai.svogame.gameMod.restarter.ServerRestarter
import ru.lavafrai.svogame.gameMod.server.GameController
import ru.lavafrai.svogame.gameMod.startup.StartupConnector

fun gameModule(
    controller: GameController,
    server: MinecraftServer,
) = module {
    single<GameController> { controller }
    single<MinecraftServer> { server }
    single<ServerConfig> { loadConfig() ?: error("Failed to load configuration. Please check svo_game_config.json") }
    single<ServerRestarter> { NaiveServerRestarter(get(), get()) }
    single<Logger> { LogUtils.getLogger() }
    single<NetworkConnector> {
        val config = get<ServerConfig>()
        if (config.testMode) {
            TestNetworkConnector(get(), get(), get(), get())
        } else {
            RedisConnector(get(), get(), get(), get())
        }
    }
    single<CoroutineScope> { CoroutineScope(Dispatchers.Default) }
    single<StartupConnector> { StartupConnector(get()) }
    single { EventServerCapabilitiesPublisher(get(), get(), get()) }
    single<NotificationManager> { NotificationManager(get()) }
    factory<Json> {
        Json {
            isLenient = true
            ignoreUnknownKeys = true
        }
    }
}
