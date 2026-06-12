package ru.lavafrai.svogame.velocity.di

import com.velocitypowered.api.proxy.ProxyServer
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
import ru.lavafrai.svogame.velocity.duel.DelegatingDuelGameStarter
import ru.lavafrai.svogame.velocity.duel.DuelGameStarter
import ru.lavafrai.svogame.velocity.duel.DuelStatsStore
import ru.lavafrai.svogame.velocity.duel.DuelManager
import ru.lavafrai.svogame.velocity.duel.DuelLeaderboardPublisher
import ru.lavafrai.svogame.velocity.duel.DuelPitRegionPublisher
import ru.lavafrai.svogame.velocity.duel.DuelRedisSubscriber
import ru.lavafrai.svogame.velocity.duel.DuelTransport
import ru.lavafrai.svogame.velocity.duel.PlayerRoutingService
import ru.lavafrai.svogame.velocity.duel.StubDuelGameStarter
import ru.lavafrai.svogame.velocity.duel.StubDuelTransport
import ru.lavafrai.svogame.velocity.spatia.SpatiaControlClient
import ru.lavafrai.svogame.velocity.spatia.SpatiaDuelGameStarter
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.spatia.SpatiaEventPoller
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import java.nio.file.Paths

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

    single { Paths.get("plugins", "svo-velocity-plugin") }
    single { SpatiaControlClient(get<VelocityConfigHolder>(), get()) }
    single { DuelStatsStore(get(), get(), get<Logger>()) }
    single<DuelTransport> { StubDuelTransport(get<ProxyServer>(), get(), get<Logger>()) }
    single { SpatiaDuelGameStarter(get<VelocityConfigHolder>(), get(), get<Logger>()) }
    single { StubDuelGameStarter(get()) }
    single<DuelGameStarter> { DelegatingDuelGameStarter(get(), get(), get()) }
    single { DuelLeaderboardPublisher(get(), get(), get(), get(), get(), get()) }
    single {
        DuelManager(
            get<SvoVelocityPlugin>(),
            get<ProxyServer>(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get<Logger>(),
        )
    }
    single { PlayerRoutingService(get(), get(), get(), get(), get<Logger>()) }
    single { DuelPitRegionPublisher(get(), get(), get(), get<Logger>()) }
    single { DuelRedisSubscriber(get(), get(), get(), get(), get<Logger>()) }
    single { SpatiaEventPoller(get(), get(), get(), get<SvoVelocityPlugin>(), get(), get(), get<Logger>()) }
}
