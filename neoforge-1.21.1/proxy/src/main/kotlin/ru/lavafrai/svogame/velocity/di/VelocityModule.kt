package ru.lavafrai.svogame.velocity.di

import kotlinx.serialization.json.Json
import org.koin.dsl.module
import org.slf4j.Logger
import ru.lavafrai.svogame.velocity.connector.GameServerConnector
import ru.lavafrai.svogame.velocity.connector.channel.redis.RedisMessageChannel
import ru.lavafrai.svogame.velocity.connector.impl.RedisGameServerConnectorImpl
import ru.lavafrai.svogame.velocity.catalog.EventServerCatalog
import ru.lavafrai.svogame.velocity.backend.SquadBackendClient
import ru.lavafrai.svogame.velocity.backend.SquadMembershipCache
import ru.lavafrai.svogame.velocity.matchmaking.TeamMatchmaker
import ru.lavafrai.svogame.velocity.returning.ReturnToLobbyService
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder

val velocityModule = module {
    single<Json> { Json { ignoreUnknownKeys = true; encodeDefaults = true } }
    single<GameServerConnector> { RedisGameServerConnectorImpl(get(), get(), get(), get(), get()) }
    single {
        EventServerCatalog(
            RedisMessageChannel(get(), get(), get(), get(), emptyList()),
            get(),
            get(),
        )
    }
    single { SquadBackendClient(get<VelocityConfigHolder>(), get()) }
    single { SquadMembershipCache(get(), get(), get(), get<Logger>()) }
    single { TeamMatchmaker(get()) }
    single { ReturnToLobbyService(get<SvoVelocityPlugin>(), get(), get<Logger>()) }
}
