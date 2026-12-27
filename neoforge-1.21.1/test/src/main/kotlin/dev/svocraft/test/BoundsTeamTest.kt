package dev.svocraft.test

import ru.lavafrai.svogame.gameMod.ctf.model.CtfMatchState
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.ctf.model.withCtfState

import com.mojang.authlib.GameProfile
import com.mojang.logging.LogUtils
import io.netty.buffer.Unpooled
import kotlinx.datetime.Instant
import kotlinx.serialization.json.Json
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.neoforged.neoforge.common.util.FakePlayer
import ru.lavafrai.svogame.gameMod.common.config.CtfSettings
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.ctf.CtfWorldProtection
import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryStatePacket
import ru.lavafrai.svogame.gameMod.ctf.usecases.CtfBoundaryUseCase
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamAssignment
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.MatchState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import java.util.UUID
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeView
import ru.lavafrai.svogame.metrics.game.MatchTeams
import ru.lavafrai.svogame.score.economy.ShopConfigManager
import dev.baechka.playerrevive_compat.ReviveCompat

/** Server-side probe. Players use the real dimension, scoreboard and team resolver.
 * Only the online roster, network transport and terminal kill action are substituted. */
object BoundsTeamTest {
    private const val DIM = "minecraft:overworld"
    private const val ATTACK = TeamManager.ATTACK_TEAM_NAME
    private const val DEFENSE = TeamManager.DEFENCE_TEAM_NAME

    private class Participant(level: ServerLevel, profile: GameProfile) : FakePlayer(level, profile) {
        var mount: Entity? = null
        var watching = false
        override fun isSpectator() = watching
        override fun getVehicle() = mount
        fun move(x: Double, y: Double = 64.5) = setPos(x, y, 0.5)
    }

    private fun box(x1: Long, x2: Long) = AABB("overworld", x1, 70, 9, x2, 60, -9)

    private fun arena(): MapInfoResult.Success {
        val spawn = Coordinates(DIM, 0, 64, 0)
        return MapInfoResult.Success(
            "bounds_probe", "", "", spawn, spawn,
            safezones = listOf(box(-4, -4)), attackRespawnZone = box(-4, -4),
            bounds = box(20, -20), forbiddenZones = listOf(box(2, 2)),
            teamZones = mapOf(
                "attack" to TeamZones(listOf(box(-25, 5), box(14, 11)), listOf(box(4, 4))),
                "defence" to TeamZones(forbiddenZones = listOf(box(-4, -4))),
                "green" to TeamZones(bounds = listOf(box(-3, 3))),
            )
        )
    }

    private fun geometry(map: MapInfoResult.Success, level: ServerLevel, state: GameServerState.InGame) {
        fun expect(team: String?, x: Double, expected: BoundaryViolation?, y: Double = 64.5,
                   z: Double = 0.5, dim: String = DIM, vehicle: Boolean = false) {
            val result = map.violation(team, dim, x, y, z, vehicle)
            check(result == expected) { "bounds: team=$team pos=$x,$y,$z dim=$dim vehicle=$vehicle expected=$expected actual=$result" }
        }
        val out = BoundaryViolation.OUTSIDE
        val banned = BoundaryViolation.FORBIDDEN
        fun stand(x: Long, y: Long = 63) = CtfWorldProtection.canPlaceStand(state, Coordinates(DIM, x, y, 0))
        check(stand(0) && stand(12) && !stand(4) && !stand(-4) && !stand(2) && !stand(6) && !stand(0, 70))
        expect(ATTACK, -20.0, null, y = 60.0, z = -9.0)
        expect(ATTACK, -20.0001, out) // Team bounds may never expand the common area.
        expect(DEFENSE, 20.9999, null, y = 70.9999, z = 9.9999)
        expect(DEFENSE, 21.0, out)
        expect(DEFENSE, 0.0, out, z = 10.0)
        expect(DEFENSE, 0.0, out, y = 71.0)
        expect(DEFENSE, 0.0, out, dim = "minecraft:the_nether", vehicle = true)
        expect(ATTACK, 5.9999, null)
        expect(ATTACK, 6.0, out)
        expect(ATTACK, 11.0, null)
        expect(ATTACK, 14.9999, null)
        expect(ATTACK, 15.0, out)
        expect(ATTACK, 4.25, banned)
        expect(DEFENSE, 4.25, null)
        expect("green", 4.25, out)
        expect("defense", -4.0, banned)
        expect("svo_defense", -4.0, banned)
        expect(DEFENSE, -3.0001, banned)
        expect(DEFENSE, -3.0, null)
        expect("Green", 4.25, null) // Arbitrary team IDs remain case-sensitive.
        expect(ATTACK, 4.25, null, y = 71.0, vehicle = true)
        expect(ATTACK, 4.25, banned, vehicle = true)
        for (team in listOf(ATTACK, DEFENSE, "green", null)) expect(team, 2.5, banned)
        check(CtfWorldProtection.shouldCancelExplosion(level, state, -3.0001, 64.0, 0.5))
        check(!CtfWorldProtection.shouldCancelExplosion(level, state, -4.0001, 64.0, 0.5))
        check(CtfWorldProtection.shouldCancelBlockChange(level, state, -4.0, 64.0, 0.5))
        check(!CtfWorldProtection.shouldCancelBlockChange(level, state, 4.25, 64.0, 0.5))
        println("SUITE PASS bounds-geometry dimensions, reversed corners, common caps, compound areas, negative safezone and vehicle height")
    }

    private fun roundTrip(packet: CtfBoundaryStatePacket) {
        val buf = FriendlyByteBuf(Unpooled.buffer())
        try {
            packet.encode(buf)
            // Legacy clients read the flags as one boolean followed by three longs.
            buf.markReaderIndex()
            check(buf.readBoolean() == packet.active && buf.readLong() == packet.remainingMillis)
            check(buf.readLong() == packet.totalMillis && buf.readLong() == packet.outsideElapsedMillis && !buf.isReadable)
            buf.resetReaderIndex()
            check(CtfBoundaryStatePacket.decode(buf) == packet && !buf.isReadable)
        } finally { buf.release() }
    }

    private fun compatibility(map: MapInfoResult.Success) {
        val codec = MapInfoResult.Success.serializer()
        val old = map.copy(teamZones = emptyMap(), forbiddenZones = emptyList())
        val oldJson = Json.encodeToString(codec, old)
        check("team_zones" !in oldJson && "forbidden_zones" !in oldJson)
        check(Json.decodeFromString(codec, oldJson) == old)
        check(old.violation(ATTACK, DIM, 4.25, 64.5, 0.5) == null)
        val current = Json.encodeToString(codec, map)
        val alias = current.replace("team_zones", "teamZones").replace("forbidden_zones", "forbiddenZones")
        for (text in listOf(current, alias)) {
            val decoded = Json.decodeFromString(codec, text)
            check(decoded == map)
            check(decoded.violation(ATTACK, DIM, 4.25, 64.5, 0.5) == BoundaryViolation.FORBIDDEN)
        }
        check(runCatching { map.copy(teamZones = map.teamZones + (ATTACK to TeamZones())) }.isFailure)
        check(runCatching { map.copy(teamZones = mapOf(" " to TeamZones())) }.isFailure)
        val buf = FriendlyByteBuf(Unpooled.buffer())
        try {
            buf.writeBoolean(true)
            buf.writeLong(700L)
            buf.writeLong(1000L)
            buf.writeLong(300L)
            check(CtfBoundaryStatePacket.decode(buf) == CtfBoundaryStatePacket(true, 700L, 1000L, 300L, false))
            check(!buf.isReadable)
        } finally { buf.release() }
        println("SUITE PASS bounds-codec default and custom map data, legacy warning")
    }

    private fun checkSides(server: MinecraftServer, match: GameServerState.InGame,
                           a: Participant, b: Participant, c: Participant) {
        val board = server.overworld().scoreboard
        val initial = MatchRuntimeAccess.currentOrNull()
        val runtime = object : MatchRuntimeView {
            override val state = match
            override val teams = TeamManager(server)
            override fun isStateInitialized() = true
            override fun isCtfActive() = true
            override fun getOngoingGameOrNull() = match.game
        }
        fun checkSide(p: Participant, id: String?, wire: String) {
            check(SvoTeamResolver.resolve(p).teamId == id)
            check(ReviveCompat.teamId(p) == id)
            check(MatchTeams.timelineName(p, match.game) == wire)
            check(ShopConfigManager.checkFilters(p, listOf("team:*")) == (id != null))
            if (id != null) check(ShopConfigManager.checkFilters(p, listOf("team:$id")))
        }
        MatchRuntimeAccess.install(runtime)
        try {
            val attack = checkNotNull(board.getPlayerTeam(ATTACK))
            val defense = checkNotNull(board.getPlayerTeam(DEFENSE))
            checkSide(a, ATTACK, "Attack")
            checkSide(b, DEFENSE, "Defense")
            checkSide(c, null, "")
            check(!MatchTeams.sameTeam(a, b) && !MatchTeams.sameTeam(b, b))
            board.addPlayerToTeam(b.scoreboardName, attack)
            checkSide(b, ATTACK, "Attack")
            check(MatchTeams.sameTeam(a, b))
            b.watching = true
            checkSide(b, null, "Spectators")
            check(!MatchTeams.sameTeam(a, b))
            check(runtime.teams.getPlayerTeam(b) == SvoTeam.Attack)
            b.watching = false
            board.removePlayerFromTeam(b.scoreboardName)
            checkSide(b, null, "")
            check(!MatchTeams.sameTeam(b, c))
            board.addPlayerToTeam(b.scoreboardName, defense)
            SvoTeamResolver.register(match.game.modeId.value) { p ->
                check(server.isSameThread)
                if (p === b) SvoTeamAssignment.SOLO else SvoTeamAssignment("green")
            }.use {
                checkSide(a, "green", "green")
                checkSide(c, "green", "green")
                checkSide(b, null, "")
                check(MatchTeams.sameTeam(a, c) && !MatchTeams.sameTeam(a, b))
                check(!ShopConfigManager.checkFilters(a, listOf("team:svo_*")))
            }
            checkSide(a, ATTACK, "Attack")
            checkSide(b, DEFENSE, "Defense")
            println("SUITE PASS side-contract CTF, spectator, reassignment, removal, custom provider and rollback")
        } finally {
            b.watching = false
            MatchRuntimeAccess.clear(runtime)
            if (initial != null) MatchRuntimeAccess.install(initial)
        }
    }

    fun run(server: MinecraftServer) {
        val level = server.overworld()
        val board = level.scoreboard
        val nonce = UUID.randomUUID().toString().take(7)
        fun player(prefix: String) = Participant(level, GameProfile(UUID.randomUUID(), prefix + nonce))
        var a = player("ZoneA")
        val b = player("ZoneB")
        val c = player("ZoneC")
        val online = listOf(a, b, c).associateBy { it.uuid }.toMutableMap()
        val created = listOf(ATTACK, DEFENSE).filter { board.getPlayerTeam(it) == null }
        val map = arena()
        val start = Instant.fromEpochMilliseconds(System.currentTimeMillis() - 10_000)
        val game = OngoingGame(
            gameId = UUID.randomUUID(), startTime = start, expectedPreparationsEnd = start,
            expectedEnd = Instant.fromEpochMilliseconds(System.currentTimeMillis() + 120_000),
            players = online.keys.map { PlayerId(it) }, attackTeam = listOf(PlayerId(a.uuid)),
            defenseTeam = listOf(PlayerId(b.uuid)), spectatorTeam = emptyList(), mapInfo = map,
        )
        var match = GameServerState.InGame(MatchState(game, game.modeId))
        val hud = mutableMapOf<UUID, CtfBoundaryStatePacket>()
        val expired = mutableListOf<UUID>()
        val returned = mutableListOf<UUID>()
        var denyOnce = true
        val bounds = CtfBoundaryUseCase(server, ServerConfig(ctf = CtfSettings(outOfBoundsSeconds = 1)),
            LogUtils.getLogger(), findPlayer = { online[it] },
            send = { player, packet ->
                check(packet.totalMillis == 1000L)
                roundTrip(packet)
                hud[player.uuid] = packet
            }, timeout = {
                if (denyOnce) {
                    denyOnce = false
                    false
                } else expired.add(it.uuid)
            }, returnToSpawn = {
                check(!it.isPassenger)
                returned += it.uuid
                (it as Participant).move(.5)
            })
        fun tick(count: Int = 1) = repeat(count) { bounds.tick(match) }
        fun fresh(player: ServerPlayer, forbidden: Boolean = false) {
            val packet = hud[player.uuid]
            check(packet != null && packet.active && packet.forbidden == forbidden &&
                packet.remainingMillis == 1000L && packet.outsideElapsedMillis == 0L) {
                "bounds: expected fresh warning for ${player.scoreboardName} forbidden=$forbidden actual=$packet"
            }
        }
        fun inactive(player: ServerPlayer) {
            check(hud[player.uuid]?.active != true) { "bounds: stale warning for ${player.scoreboardName}: ${hud[player.uuid]}" }
        }
        try {
            created.forEach { board.addPlayerTeam(it) }
            val attack = checkNotNull(board.getPlayerTeam(ATTACK))
            val defense = checkNotNull(board.getPlayerTeam(DEFENSE))
            board.addPlayerToTeam(a.scoreboardName, attack)
            board.addPlayerToTeam(b.scoreboardName, defense)
            checkSides(server, match, a, b, c)
            compatibility(map)
            geometry(map, level, match)

            val normal = match
            val bases = map.copy(teamZones = mapOf(
                "attack" to TeamZones(preparationZones = listOf(box(-1, 0), box(0, 1))),
                "defence" to TeamZones(preparationZones = listOf(box(0, 3))),
            ))
            match = GameServerState.InGame(MatchState(game.copy(mapInfo = bases), game.modeId))
            val encoded = Json.encodeToString(MapInfoResult.Success.serializer(), bases)
            check("preparation_zones" in encoded)
            check(Json.decodeFromString(MapInfoResult.Success.serializer(),
                encoded.replace("preparation_zones", "preparationZones")) == bases)
            check(bases.violation(ATTACK, DIM, -3.75, 64.5, .5, false, false) == null)
            check(bases.violation(ATTACK, DIM, -3.75, 64.5, .5, false, true) == BoundaryViolation.PREPARATION)
            check(bases.violation(DEFENSE, DIM, 2.5, 64.5, .5, false, true) == BoundaryViolation.FORBIDDEN)
            a.move(1.999)
            b.move(3.9)
            tick()
            inactive(a)
            inactive(b)
            a.move(-3.75) // Safezone applies to damage, never the deadline.
            tick(19)
            check(hud.getValue(a.uuid).preparation && !hud.getValue(a.uuid).forbidden && expired.isEmpty())
            a.move(-1.0)
            tick()
            inactive(a)
            a.move(-3.75)
            denyOnce = false
            tick(20)
            check(expired.isEmpty() && hud.getValue(a.uuid).preparation)
            tick()
            check(expired == listOf(a.uuid))
            inactive(a)
            expired.clear()
            denyOnce = true
            a.move(.5)
            tick()
            a.move(-3.75)
            tick(19)
            check(hud.getValue(a.uuid).preparation && expired.isEmpty())
            b.move(4.0) // Same tick departure has no warning yet.
            match = match.withCtfState(CtfMatchState(GamePhase.Game))
            bounds.endPreparation(match)
            check(returned.toSet() == setOf(a.uuid, b.uuid) && returned.size == 2)
            inactive(a)
            inactive(b)
            a.move(-3.75)
            tick(21)
            check(expired.isEmpty() && !bounds.hasWarnings())
            match = normal
            bounds.clear()
            println("SUITE PASS CTF preparation union, both sides, return on phase change and no leaked deadline")

            a.move(4.25)
            b.move(4.25)
            c.move(24.0)
            tick()
            fresh(a, true)
            inactive(b)
            inactive(c)
            a.move(-3.75)
            b.move(-3.75)
            tick()
            inactive(a)
            fresh(b, true)
            tick(19)
            check(expired.isEmpty())
            tick()
            check(hud.getValue(b.uuid).remainingMillis == 0L && bounds.hasWarnings() && !denyOnce)
            tick(4)
            check(expired.isEmpty())
            tick()
            check(expired == listOf(b.uuid)) { "the defending player must time out in the attacker's protected base" }
            inactive(b)
            expired.clear()
            b.move(0.0)
            a.move(8.0)
            tick()
            fresh(a)
            inactive(b)
            tick(9)
            a.move(4.25)
            tick(10)
            check(expired.isEmpty() && hud.getValue(a.uuid).forbidden)
            tick()
            check(expired == listOf(a.uuid)) { "timeout should follow 20 full ticks, including a change of restricted area" }
            inactive(a)
            a.move(0.0)
            tick()
            check(!bounds.hasWarnings())

            a.move(24.0)
            tick(16)
            board.addPlayerToTeam(a.scoreboardName, defense)
            tick()
            fresh(a)
            tick(14)
            match = GameServerState.InGame(MatchState(game.copy(gameId = UUID.randomUUID()), game.modeId))
            tick()
            fresh(a)
            tick(14)
            a = Participant(level, a.gameProfile).also { it.move(24.0); online[it.uuid] = it }
            tick()
            fresh(a)
            tick(12)
            online.remove(a.uuid)
            tick()
            check(!bounds.hasWarnings())
            hud.remove(a.uuid)
            online[a.uuid] = a
            tick()
            fresh(a)
            a.watching = true
            tick()
            inactive(a)
            a.watching = false
            tick()
            fresh(a)
            a.health = 0f
            tick()
            inactive(a)
            a.health = 20f
            board.removePlayerFromTeam(a.scoreboardName)
            tick()
            inactive(a)
            check(expired.size == 1)

            board.addPlayerToTeam(a.scoreboardName, attack)
            a.move(0.0, 85.0)
            tick()
            fresh(a)
            val vehicle = checkNotNull(BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:bmp_2")).create(level))
            a.mount = vehicle
            tick()
            inactive(a)
            a.move(25.0, 85.0)
            tick()
            fresh(a)
            a.mount = null
            vehicle.discard()
            a.move(0.0)
            tick()
            check(!bounds.hasWarnings())

            val custom = SvoTeamResolver.register(GameModeIds.CTF.value) { p ->
                when (p.uuid) {
                    c.uuid -> SvoTeamAssignment("green")
                    a.uuid -> SvoTeamAssignment.OBSERVER
                    else -> SvoTeamAssignment("attack")
                }
            }
            try {
                c.move(4.25)
                a.move(4.25)
                b.move(4.25)
                tick()
                fresh(c)
                fresh(b, true)
                inactive(a)
            } finally { custom.close() }
            tick()
            inactive(c)
            inactive(b)
            fresh(a, true)

            val ctf = match
            match = ctf.copy(match = ctf.match.copy(game = ctf.game.copy(players = listOf(PlayerId(b.uuid)))))
            tick()
            inactive(a)
            check(!bounds.hasWarnings())
            match = ctf
            tick()
            fresh(a, true)
            val extraction = ctf.game.copy(modeId = GameModeIds.EXTRACTION)
            match = GameServerState.InGame(MatchState(extraction, extraction.modeId))
            tick()
            inactive(a)
            check(!bounds.hasWarnings())
            match = ctf
            tick()
            fresh(a, true)
            bounds.clear()
            inactive(a)
            check(!bounds.hasWarnings())
            check(expired == listOf(a.uuid))
            println("SUITE PASS bounds-teams three players, team changes, HUD packets, timeout, dimension, death, reconnect, mount and mode provider")
        } finally {
            bounds.clear()
            listOf(a, b, c).forEach { board.removePlayerFromTeam(it.scoreboardName) }
            created.forEach { board.getPlayerTeam(it)?.let { team -> board.removePlayerTeam(team) } }
        }
    }
}
