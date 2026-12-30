package dev.svocraft.test

import com.mojang.authlib.GameProfile
import io.netty.buffer.Unpooled
import kotlinx.datetime.Instant
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.neoforged.fml.ModList
import net.neoforged.neoforge.common.util.FakePlayer
import ru.lavafrai.svogame.gameMod.common.config.MapMarkerSettings
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMarkerType
import ru.lavafrai.svogame.gameMod.common.map.CommonMapMetadata
import ru.lavafrai.svogame.gameMod.common.map.CommonMapPolicy
import ru.lavafrai.svogame.gameMod.common.map.CommonMapServerState
import ru.lavafrai.svogame.gameMod.common.map.MapUnitSide
import ru.lavafrai.svogame.gameMod.common.map.PlayerMapPins
import ru.lavafrai.svogame.gameMod.common.map.compassFor
import ru.lavafrai.svogame.gameMod.common.map.network.CompassKind
import ru.lavafrai.svogame.gameMod.common.map.network.CompassPacket
import ru.lavafrai.svogame.gameMod.common.map.network.CompassPoint
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkerDto
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkersS2CPacket
import ru.lavafrai.svogame.gameMod.common.map.network.SetPlayerMapMarkerC2SPacket
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamAssignment
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.MatchState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeView
import ru.lavafrai.svogame.shared.models.AABB
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.TriggerMap
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import ru.lavafrai.svogame.shared.models.match.TriggerSides
import team.creative.playerrevive.server.PlayerReviveServer
import java.util.UUID

/** Exercises the production marker store and visibility filters without connecting real clients. */
object MapTeamTest {
    private class Rider(level: ServerLevel, name: String) : FakePlayer(level, GameProfile(UUID.randomUUID(), name)) {
        var seat: Entity? = null
        var watching = false
        override fun getVehicle() = seat
        override fun isSpectator() = watching
    }

    fun run(server: MinecraftServer) {
        val level = server.overworld()
        val board = level.scoreboard
        val suffix = UUID.randomUUID().toString().take(7)
        fun fake(prefix: String) = Rider(level, prefix + suffix)
        val red = board.addPlayerTeam("mapRed$suffix")
        val blue = board.addPlayerTeam("mapBlue$suffix")
        val green = board.addPlayerTeam(TeamManager.extractionTeamName("g$suffix"))
        try {
            val a = fake("MapA")
            val b = fake("MapB")
            val c = fake("MapC")
            val d = fake("MapD")
            val e = fake("MapE")
            val f = fake("MapF")
            val solo = fake("MapSolo")
            val players = listOf(a, b, c, d, e, f, solo)
            board.addPlayerToTeam(a.scoreboardName, red)
            board.addPlayerToTeam(b.scoreboardName, red)
            board.addPlayerToTeam(c.scoreboardName, blue)
            board.addPlayerToTeam(d.scoreboardName, blue)
            board.addPlayerToTeam(e.scoreboardName, green)
            board.addPlayerToTeam(f.scoreboardName, green)
            check(SvoTeamResolver.resolve(e, "extraction").teamId == "g$suffix")
            val map = CommonMapMetadata.fallback()
            val pins = PlayerMapPins()
            val all = CommonMapPolicy()
            val placement = SetPlayerMapMarkerC2SPacket(map.mapId, 17.0, -23.0)
            fun snapshot(policy: CommonMapPolicy = all) = pins.snapshot(server, players, map, policy)

            check(!CommonMapServerState.canUseMap(a, map.mapId))
            check(!pins.set(a, placement.copy(mapId = "bad-id"), map, all))
            check(!pins.set(a, placement.copy(x = Double.NaN), map, all))
            check(!pins.set(a, placement.copy(z = Double.POSITIVE_INFINITY), map, all))
            check(!pins.set(a, placement.copy(x = map.bounds.maxX + 1.0), map, all))
            check(!pins.set(a, placement, map, all.copy(allowMarkers = false)))
            check(pins.set(a, placement, map, all))
            check(!pins.set(a, placement.copy(x = 21.0), map, all))
            check(pins.set(c, placement.copy(z = 24.0), map, all))

            val visible = snapshot()
            val forB = visible.markersFor(b)
            check(forB.size == 2 && forB.all { it.ownerUuid == a.uuid && it.name == a.scoreboardName })
            check(forB.map { it.id }.distinct().size == 2)
            check(forB.single { it.type == CommonMapMarkerType.PLAYER_MARKER }.x == placement.x)
            check(forB.single { it.type == CommonMapMarkerType.TEAMMATE }.x == a.x)
            check(visible.markersFor(d).let { list -> list.size == 2 && list.all { it.ownerUuid == c.uuid } })
            check(visible.markersFor(solo).isEmpty())
            check(visible.markersFor(e).single().ownerUuid == f.uuid)
            // Same team, synced pins on the tablet, strictly personal pins on the compass.
            check(visible.compassFor(a).single().kind == CompassKind.PERSONAL)
            check(visible.compassFor(b).isEmpty() && visible.compassFor(d).isEmpty())
            val flag = CompassPoint(CompassKind.FLAG, 10.0, -35.0)
            check(visible.compassFor(b, flag) == listOf(flag))
            val exits = listOf(50.0, 10.0, 25.0).map { CompassPoint(CompassKind.EVACUATION, a.x + it, a.z) }
            val evac = visible.compassFor(a, exits = exits)
            check(evac.first() == exits[1] && evac[1].kind == CompassKind.PERSONAL && evac.size == 4)
            val update = CompassPacket(UUID.randomUUID(), map.dimension, evac)
            val compassWire = FriendlyByteBuf(Unpooled.buffer())
            try {
                update.encode(compassWire, 0)
                check(CompassPacket.decode(compassWire, 0) == update && !compassWire.isReadable)
                CompassPacket.CLEAR.encode(compassWire)
                check(CompassPacket.decode(compassWire) == CompassPacket.CLEAR && !compassWire.isReadable)
            } finally {
                compassWire.release()
            }
            println("SUITE PASS compass personal pins only, primary objective, exits, optional packet and clear")

            if (ModList.get().isLoaded("playerrevive")) {
                val bleeding = PlayerReviveServer.getBleeding(a)
                bleeding.knockOut(a, a.damageSources().generic())
                try {
                    val wounded = snapshot()
                    check(wounded.markersFor(b).single { it.type == CommonMapMarkerType.WOUNDED }
                        .let { it.ownerUuid == a.uuid && it.id == forB.single { it.type == CommonMapMarkerType.TEAMMATE }.id })
                    check(wounded.markersFor(c).none { it.ownerUuid == a.uuid })
                    check(wounded.markersFor(a).none { it.type == CommonMapMarkerType.WOUNDED })
                    check(snapshot(all.copy(showTeammates = false)).markersFor(b).none { it.type == CommonMapMarkerType.WOUNDED })
                    val start = b.position()
                    b.setPos(a.x + 50, a.y, a.z)
                    check(wounded.compassFor(b).single().kind == CompassKind.WOUNDED)
                    check(wounded.compassFor(a).single().kind == CompassKind.PERSONAL)
                    check(wounded.compassFor(c).none { it.kind == CompassKind.WOUNDED })
                    check(snapshot(all.copy(showTeammates = false)).compassFor(b).isEmpty())
                    b.setPos(a.x + 50.01, a.y, a.z)
                    check(wounded.compassFor(b).isEmpty())
                    b.setPos(start)
                } finally {
                    bleeding.revive(a)
                }
                check(snapshot().compassFor(b).isEmpty())
                println("SUITE PASS compass wounded radius 50 m, own/team privacy, recovery and visibility rule")
                check(snapshot().markersFor(b) == forB)
                println("SUITE PASS map wounded ally, opponent isolation, visibility rule and recovery")
            }

            val truck = checkNotNull(
                BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:truck")).create(level)
            )
            truck.setPos(14.5, 65.0, -20.5)
            a.seat = truck
            b.seat = truck
            val occupied = snapshot()
            val vehicle = occupied.markersFor(b).single { it.type == CommonMapMarkerType.VEHICLE }
            check(vehicle.id == truck.uuid && vehicle.ownerUuid == null && vehicle.name == truck.type.descriptionId)
            check(vehicle.x == truck.x && vehicle.z == truck.z && vehicle.side == MapUnitSide.FRIENDLY)
            check(vehicle.crew == listOf(a.scoreboardName, b.scoreboardName))
            c.seat = truck
            val mixed = snapshot()
            check(mixed.markersFor(b).single { it.id == truck.uuid }.crew == vehicle.crew)
            check(mixed.markersFor(c).single { it.id == truck.uuid }.crew == listOf(c.scoreboardName))
            c.seat = null
            check(occupied.markersFor(a).none { it.type == CommonMapMarkerType.TEAMMATE })
            check(occupied.markersFor(c).none { it.id == truck.uuid })
            check(snapshot(all.copy(showTeammates = false)).markersFor(b).none { it.id == truck.uuid })
            check(!occupied.observing(solo))
            val observation = MapMarkersS2CPacket(
                listOf(vehicle.copy(side = MapUnitSide.RED)), allowMarkers = false,
                syncTeamMarkers = false, observing = true,
            )
            val wire = FriendlyByteBuf(Unpooled.buffer())
            try {
                observation.encode(wire)
                check(MapMarkersS2CPacket.decode(wire) == observation && !wire.isReadable)
            } finally {
                wire.release()
            }
            b.seat = null
            val oneRider = snapshot()
            check(oneRider.markersFor(b).contains(vehicle.copy(crew = listOf(a.scoreboardName))))
            check(oneRider.markersFor(a).single { it.type == CommonMapMarkerType.TEAMMATE }.ownerUuid == b.uuid)
            a.seat = null
            check(snapshot().markersFor(b) == forB)
            println("SUITE PASS map vehicle deduplication, seat privacy, empty vehicle removal and observer packet")

            // Advance the pin clock without changing the speed of Minecraft's server tick.
            var elapsed = 0L
            val timed = PlayerMapPins { elapsed }
            check(timed.set(a, placement, map, all))
            fun at(ms: Long): List<MapMarkerDto> {
                elapsed = ms
                return timed.snapshot(server, players, map, all).markersFor(b)
            }
            val initial = at(0)
            val pin = initial.single { it.type == CommonMapMarkerType.PLAYER_MARKER }
            val timer = checkNotNull(pin.lifetime)
            check(timer.alpha(0) == 255 && timer.alpha(60_000) == 255)
            check(timer.alpha(75_000) == 128 && timer.alpha(89_999) == 1 && timer.alpha(90_000) == 0)
            check(initial == at(75_000)) // unchanged packet, including on reopen
            val buf = FriendlyByteBuf(Unpooled.buffer())
            try {
                pin.encode(buf, elapsed)
                val received = MapMarkerDto.decode(buf, 1_000_000L)
                check(!buf.isReadable && received.id == pin.id)
                val local = checkNotNull(received.lifetime)
                check(local.alpha(1_000_000L) == 128 && local.alpha(1_015_000L) == 0)
            } finally {
                buf.release()
            }
            check(at(89_999).size == 2)
            val ally = at(90_000).single()
            check(timed.isEmpty && ally.type == CommonMapMarkerType.TEAMMATE && ally.lifetime == null)
            check(at(180_000).single() == ally)
            val customTimer = PlayerMapPins(MapMarkerSettings(1, 3)) { elapsed }
            check(customTimer.set(a, placement, map, all))
            val altered = customTimer.snapshot(server, players, map, all).markersFor(b).single { it.lifetime != null }
            check(altered.id != pin.id && altered.lifetime?.alpha(elapsed + 2_000) == 128)
            elapsed += 3_000
            check(customTimer.snapshot(server, players, map, all).markersFor(a).none { it.lifetime != null })
            println("SUITE PASS map-pin-fade 60/75/90 s, relative clock, stale removal, custom 1/3 s, allies retained")

            val privatePins = snapshot(all.copy(syncTeamMarkers = false))
            check(privatePins.markersFor(b).single().type == CommonMapMarkerType.TEAMMATE)
            check(privatePins.markersFor(a).any { it.type == CommonMapMarkerType.PLAYER_MARKER && it.ownerUuid == a.uuid })
            check(privatePins.compassFor(a).single().kind == CompassKind.PERSONAL && privatePins.compassFor(b).isEmpty())
            check(snapshot(all.copy(showTeammates = false)).markersFor(b).single().type == CommonMapMarkerType.PLAYER_MARKER)
            board.addPlayerToTeam(a.scoreboardName, blue)
            val switched = snapshot()
            check(switched.compassFor(a).isEmpty())
            check(switched.markersFor(b).isEmpty())
            check(switched.markersFor(d).none { it.type == CommonMapMarkerType.PLAYER_MARKER && it.ownerUuid == a.uuid })
            check(pins.remove(c) && !pins.remove(c))
            check(snapshot().markersFor(d).none { it.type == CommonMapMarkerType.PLAYER_MARKER })
            check(pins.set(b, placement, map, all))
            check(snapshot(all.copy(allowMarkers = false)).markersFor(b).isEmpty())
            check(pins.isEmpty)

            // Cross two scoreboard teams deliberately. The custom mode supplies the only grouping.
            val registration = SvoTeamResolver.register(SvoTeamResolver.activeMode(server)) { player ->
                when (player.uuid) {
                    e.uuid, b.uuid -> SvoTeamAssignment("green")
                    f.uuid -> SvoTeamAssignment.OBSERVER
                    a.uuid -> SvoTeamAssignment("red")
                    else -> SvoTeamAssignment("blue")
                }
            }
            try {
                check(!pins.set(f, placement, map, all))
                check(pins.set(e, placement, map, all))
                val custom = snapshot()
                check(!custom.observing(f)) // A mode's generic spectator flag alone never grants access to other sides.
                check(custom.markersFor(f).isEmpty())
                check(custom.markersFor(b).let { list -> list.size == 2 && list.all { it.ownerUuid == e.uuid } })
                check(custom.markersFor(b).all { it.side == MapUnitSide.GREEN })
                check(custom.markersFor(a).isEmpty())
                check(custom.markersFor(c).none { it.ownerUuid == e.uuid })
            } finally {
                registration.close()
            }
            check(snapshot().markersFor(f).single().ownerUuid == e.uuid)
            check(pins.isEmpty)
            println("SUITE PASS map teams, pins, policies, ownership, validation, team changes and custom provider")
        } finally {
            board.removePlayerTeam(red)
            board.removePlayerTeam(blue)
            board.removePlayerTeam(green)
        }
        checkCtfView(server, suffix)
    }

    /** A roster entry and the actual observer team must agree. Neither a guest nor a temporary camera qualifies. */
    private fun checkCtfView(server: MinecraftServer, suffix: String) {
        val level = server.overworld()
        val board = level.scoreboard
        val prior = MatchRuntimeAccess.currentOrNull()
        val created = mutableListOf<net.minecraft.world.scores.PlayerTeam>()
        val players = mutableListOf<Rider>()
        fun player(prefix: String, teamName: String, watching: Boolean = false): Rider {
            val team = board.getPlayerTeam(teamName) ?: board.addPlayerTeam(teamName).also(created::add)
            return Rider(level, prefix + suffix).also {
                players.add(it)
                board.addPlayerToTeam(it.scoreboardName, team)
                it.watching = watching
            }
        }
        try {
            val red = player("Atk", TeamManager.ATTACK_TEAM_NAME)
            val blue = player("Def", TeamManager.DEFENCE_TEAM_NAME)
            val judge = player("Obs", TeamManager.SPECTATOR_TEAM_NAME, true)
            val guest = player("Guest", TeamManager.SPECTATOR_TEAM_NAME, true)
            val camera = player("Temp", TeamManager.ATTACK_TEAM_NAME, true)
            val spawn = Coordinates("overworld", 0, -60, 0)
            val box = AABB("overworld", -50, -64, -50, 50, 320, 50)
            val now = Instant.fromEpochMilliseconds(System.currentTimeMillis())
            val game = OngoingGame(
                gameId = UUID.randomUUID(), startTime = now, expectedPreparationsEnd = now, expectedEnd = now,
                players = players.filter { it !== guest }.map { PlayerId(it.uuid) },
                attackTeam = listOf(PlayerId(red.uuid), PlayerId(camera.uuid)), defenseTeam = listOf(PlayerId(blue.uuid)),
                spectatorTeam = listOf(PlayerId(judge.uuid)),
                mapInfo = MapInfoResult.Success("map_ctf", "", "", spawn.copy(x = -25), spawn.copy(x = 25),
                    attackRespawnZone = box, bounds = box),
            )
            var running = game
            MatchRuntimeAccess.install(object : MatchRuntimeView {
                override val state get() = GameServerState.InGame(MatchState(running, running.modeId))
                override val teams = TeamManager(server)
                override fun isStateInitialized() = true
                override fun isCtfActive() = running.modeId == GameModeIds.CTF
                override fun getOngoingGameOrNull() = running
            })
            val store = PlayerMapPins()
            val map = CommonMapMetadata.fallback()
            val policy = CommonMapPolicy()
            val pin = SetPlayerMapMarkerC2SPacket(map.mapId, 2.0, 3.0)
            check(store.set(red, pin, map, policy) && !store.set(judge, pin, map, policy))
            val view = store.snapshot(server, players, map, policy)
            check(view.compassFor(judge).isEmpty() && view.compassFor(guest).isEmpty())
            check(view.observing(judge) && view.markersFor(judge).filter { it.type == CommonMapMarkerType.TEAMMATE }
                .associate { it.ownerUuid to it.side } == mapOf(red.uuid to MapUnitSide.RED, blue.uuid to MapUnitSide.BLUE))
            val blueView = view.markersFor(blue).single()
            check(blueView.type == CommonMapMarkerType.BASE && blueView.x == -25.0 && blueView.side == MapUnitSide.RED)
            val redView = view.markersFor(red)
            val base = redView.single { it.type == CommonMapMarkerType.BASE }
            val teamPin = redView.single { it.type == CommonMapMarkerType.PLAYER_MARKER }
            check(base.x == 25.0 && base.side == MapUnitSide.BLUE && base.ownerUuid == null)
            check(teamPin.side == MapUnitSide.RED)
            check(view.markersFor(judge).count { it.type == CommonMapMarkerType.BASE } == 2)
            val packet = MapMarkersS2CPacket(listOf(base, teamPin.copy(lifetime = null),
                teamPin.copy(type = CommonMapMarkerType.WOUNDED, lifetime = null)))
            val wire = FriendlyByteBuf(Unpooled.buffer())
            try {
                packet.encode(wire, extended = true)
                check(MapMarkersS2CPacket.decode(wire, extended = true) == packet && !wire.isReadable)
                packet.forLegacyClient().encode(wire)
                val legacy = MapMarkersS2CPacket.decode(wire).markers
                check(!wire.isReadable && legacy.map { it.type } ==
                    listOf(CommonMapMarkerType.PLAYER_MARKER, CommonMapMarkerType.TEAMMATE))
                check(legacy[0].side == MapUnitSide.FRIENDLY && legacy[1].side == MapUnitSide.RED)
            } finally {
                wire.release()
            }
            for (id in listOf("superbwarfare:truck", "mcsp:m1a2")) {
                val unit = checkNotNull(BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse(id)).create(level))
                red.seat = unit
                blue.seat = unit
                val mixed = store.snapshot(server, players, map, policy)
                check(mixed.markersFor(judge).single { it.type == CommonMapMarkerType.VEHICLE }.crew.toSet() ==
                    setOf(red.scoreboardName, blue.scoreboardName))
                check(mixed.markersFor(red).single { it.id == unit.uuid }.crew == listOf(red.scoreboardName))
                check(mixed.markersFor(blue).single { it.id == unit.uuid }.crew == listOf(blue.scoreboardName))
                red.seat = null
                blue.seat = null
            }
            for (p in listOf(guest, camera)) check(!view.observing(p) && view.markersFor(p).isEmpty())
            board.removePlayerFromTeam(judge.scoreboardName)
            val revoked = store.snapshot(server, players, map, policy)
            check(!revoked.observing(judge) && revoked.markersFor(judge).isEmpty())
            println("SUITE PASS CTF observer map, guest and temporary spectator isolation, pin privacy and role revocation")

            val triggerTeam = TeamManager.TRIGGER_TEAM_PREFIX + "red"
            val scoreboardTeam = board.getPlayerTeam(triggerTeam) ?: board.addPlayerTeam(triggerTeam).also(created::add)
            board.addPlayerToTeam(red.scoreboardName, scoreboardTeam)
            val trigger = TriggerMap(0.0, 0.0,
                mapOf("red" to spawn.copy(x = -25), "blue" to spawn.copy(x = 25), "green" to spawn.copy(z = 25)))
            for (count in 2..3) {
                running = game.copy(modeId = GameModeIds.TRIGGER, mapInfo = game.mapInfo.copy(trigger = trigger),
                    matchBootSpec = MatchBootSpec(game.gameId, GameModeIds.TRIGGER, MapId(game.mapInfo.mapId), TriggerSides.roster(count)))
                val bases = store.snapshot(server, players, map, policy.copy(showTeammates = false)).markersFor(red)
                    .filter { it.type == CommonMapMarkerType.BASE }
                check(bases.map { it.side }.toSet() ==
                    if (count == 2) setOf(MapUnitSide.BLUE) else setOf(MapUnitSide.BLUE, MapUnitSide.GREEN))
            }
            println("SUITE PASS map bases for active opponents, team pin colors, extended and legacy marker packets")
        } finally {
            if (prior != null) MatchRuntimeAccess.install(prior)
            else MatchRuntimeAccess.currentOrNull()?.let(MatchRuntimeAccess::clear)
            players.forEach { board.removePlayerFromTeam(it.scoreboardName) }
            created.forEach(board::removePlayerTeam)
        }
    }
}

