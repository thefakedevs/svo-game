package dev.svocraft.test

import com.mojang.authlib.GameProfile
import kotlinx.datetime.Instant
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.common.util.FakePlayer
import ru.lavafrai.svogame.gameMod.shared.api.events.GameEndedEvent
import ru.lavafrai.svogame.gameMod.shared.api.events.GameResumedEvent
import ru.lavafrai.svogame.gameMod.shared.api.events.GameStartedEvent
import ru.lavafrai.svogame.metrics.api.FragType
import ru.lavafrai.svogame.metrics.api.SvoDamageEvent
import ru.lavafrai.svogame.metrics.api.SvoFragEvent
import ru.lavafrai.svogame.metrics.config.MetricsConfig
import ru.lavafrai.svogame.metrics.damage.PlayerDamageData
import ru.lavafrai.svogame.metrics.util.toNamedUuid
import ru.lavafrai.svogame.shared.models.AABB
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import java.net.URI
import java.util.UUID

/** Local probe only. Never include this class in distributable mods. */
object MatchTest {
    private var match: OngoingGame? = null

    fun start(p: ServerPlayer): String {
        check(match == null)
        val api = MetricsConfig.API_URL.get().trim()
        check(api.isEmpty() || URI.create(api).host in setOf("localhost", "127.0.0.1", "[::1]")) {
            "The metrics probe requires a local endpoint"
        }
        val dim = p.level().dimension().location().toString()
        val spawn = Coordinates(dim, 0, 64, 0)
        val bounds = AABB(dim, -10, -64, -10, 10, 320, 10)
        val now = System.currentTimeMillis()
        val attack = listOf(PlayerId(p.uuid), PlayerId(UUID.randomUUID()))
        val defense = listOf(PlayerId(UUID.randomUUID()))
        val game = OngoingGame(
            gameId = UUID.randomUUID(),
            startTime = Instant.fromEpochMilliseconds(now),
            expectedPreparationsEnd = Instant.fromEpochMilliseconds(now + 1000),
            expectedEnd = Instant.fromEpochMilliseconds(now + 60000),
            players = attack + defense,
            attackTeam = attack,
            defenseTeam = defense,
            spectatorTeam = emptyList(),
            mapInfo = MapInfoResult.Success(
                "local_probe", "", "", spawn, spawn,
                attackRespawnZone = bounds, bounds = bounds,
            )
        )
        match = game
        NeoForge.EVENT_BUS.post(GameStartedEvent(game))
        NeoForge.EVENT_BUS.post(GameResumedEvent(game))
        return game.gameId.toString()
    }

    fun frag(p: ServerPlayer, teamKill: Boolean, suicide: Boolean) {
        val game = checkNotNull(match)
        val victim = when {
            suicide -> p
            teamKill -> FakePlayer(p.serverLevel(), GameProfile(game.attackTeam.last().uuid, "AllyProbe"))
            else -> FakePlayer(p.serverLevel(), GameProfile(game.defenseTeam.single().uuid, "EnemyProbe"))
        }
        frag(p, victim, teamKill, suicide)
    }

    fun frag(p: ServerPlayer, victim: ServerPlayer, teamKill: Boolean, suicide: Boolean = false) {
        val killer = p.toNamedUuid()
        val history = PlayerDamageData(20f, mutableMapOf(killer to 20f))
        val now = System.currentTimeMillis()
        val type = if (suicide) FragType.Suicide(emptyList()) else FragType.Kill(killer, emptyList())
        NeoForge.EVENT_BUS.post(SvoDamageEvent(victim, p, 20f, "tacz:gun", "tacz:ak47", true, now))
        NeoForge.EVENT_BUS.post(SvoFragEvent(
            victim, p, history.totalDamage, p.damageSources().playerAttack(p),
            "tacz:gun", "tacz:ak47", history, history.sortedDamagers, history.topDamager,
            type, teamKill, now
        ))
    }

    fun end() {
        NeoForge.EVENT_BUS.post(GameEndedEvent(checkNotNull(match), SvoTeam.Attack))
        match = null
    }
}
