package ru.lavafrai.svogame.velocity.di

import kotlinx.serialization.json.Json
import org.koin.dsl.module
import ru.lavafrai.svogame.velocity.connector.GameServerConnector
import ru.lavafrai.svogame.velocity.connector.impl.RedisGameServerConnectorImpl

val velocityModule = module {
    single<Json> { Json { ignoreUnknownKeys = true; encodeDefaults = true } }
    single<GameServerConnector> { RedisGameServerConnectorImpl(get(), get(), get(), get(), get()) }
}