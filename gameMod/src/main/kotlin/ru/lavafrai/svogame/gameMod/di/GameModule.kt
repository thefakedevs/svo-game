package ru.lavafrai.svogame.gameMod.di

import com.mojang.logging.LogUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import net.minecraft.server.MinecraftServer
import org.koin.dsl.module
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import ru.lavafrai.svogame.gameMod.config.loadConfig
import ru.lavafrai.svogame.gameMod.network.redis.RedisConnector
import ru.lavafrai.svogame.gameMod.restarter.NaiveServerRestarter
import ru.lavafrai.svogame.gameMod.restarter.ServerRestarter

fun gameModule(
    server: MinecraftServer,
) = module {
    single<MinecraftServer> { server }
    single<ServerConfig> { loadConfig() ?: error("Failed to load configuration. Please check svo_game_config.json") }
    single<ServerRestarter> { NaiveServerRestarter(get(), get()) }
    single<Logger> { LogUtils.getLogger() }
    single<RedisConnector> { RedisConnector(get(), get(), get(), get()) }
    single<CoroutineScope> { CoroutineScope(Dispatchers.Default) }
    factory<Json> {
        Json {
            prettyPrint = true
            isLenient = true
            ignoreUnknownKeys = true
        }
    }
}