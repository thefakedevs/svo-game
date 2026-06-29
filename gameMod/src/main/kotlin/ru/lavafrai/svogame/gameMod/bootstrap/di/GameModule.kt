package ru.lavafrai.svogame.gameMod.bootstrap.di

import com.mojang.logging.LogUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import net.minecraft.server.MinecraftServer
import org.koin.dsl.module
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.platform.ServerNotificationGateway
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.common.config.loadConfig
import ru.lavafrai.svogame.gameMod.common.network.NetworkConnector
import ru.lavafrai.svogame.gameMod.common.network.redis.RedisConnector
import ru.lavafrai.svogame.gameMod.common.network.test.TestNetworkConnector
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.modes.EventServerCapabilitiesPublisher
import ru.lavafrai.svogame.gameMod.common.restarter.NaiveServerRestarter
import ru.lavafrai.svogame.gameMod.common.restarter.ServerRestarter
import ru.lavafrai.svogame.gameMod.bootstrap.controllers.MatchController
import ru.lavafrai.svogame.gameMod.common.startup.StartupConnector

fun gameModule(
    controller: MatchController,
    server: MinecraftServer,
) = module {
    single<MatchController> { controller }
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
    single<CoroutineScope> { CoroutineScope(Dispatchers.IO) }
    single<StartupConnector> { StartupConnector(get()) }
    single<TeamManager> { TeamManager(get()) }
    single { EventServerCapabilitiesPublisher(get(), get(), get()) }
    single<ServerNotificationGateway> { ServerNotificationGateway(get()) }
    factory<Json> {
        Json {
            isLenient = true
            ignoreUnknownKeys = true
        }
    }
}
