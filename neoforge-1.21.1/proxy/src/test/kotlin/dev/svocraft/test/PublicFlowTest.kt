package dev.svocraft.test

import kotlinx.serialization.json.*
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.configs.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.match.ServerPhase.*
import ru.lavafrai.svogame.velocity.match.*
import java.time.Instant
import java.util.UUID
import kotlin.random.Random

internal val testCatalog = EventServerCapabilities(
    installedModes = listOf(
        GameModeDescriptor(GameModeIds.TRIGGER, rules = listOf(
            RuleDescriptor("scoreLimit", RuleType.INTEGER, JsonPrimitive(600), min = 1.0),
            RuleDescriptor("time", RuleType.DURATION, JsonPrimitive(30), min = 0.0),
            RuleDescriptor("win", RuleType.ENUM, JsonPrimitive("points"),
                options = listOf(RuleOption("points"), RuleOption("time"))),
        ), teams = TriggerSides.names.map { TeamDescriptor(it.key, it.value) }, lateJoin = true),
        GameModeDescriptor(GameModeIds.CTF, teams = listOf(TeamDescriptor("attack", "A"), TeamDescriptor("defense", "D")),
            lateJoin = true)),
    availableMaps = listOf(MapId("two"), MapId("three"), MapId("flag")),
    maps = listOf(MapCapability("two", "base.zip", mapOf("trigger" to listOf(2))),
        MapCapability("three", "base.zip", mapOf("trigger" to listOf(3))),
        MapCapability("flag", "flag.zip", mapOf("ctf" to listOf(2)))),
)
internal val testPresets = linkedMapOf("a" to Preset("first", "two", "trigger", 2),
    "b" to Preset("second", "three", "trigger", 3), "c" to Preset("third", "flag", "ctf", 2),
    "d" to Preset("fourth", "two", "trigger", 2, buildJsonObject { put("scoreLimit", 400) }))

fun testPublicFlow() {
    val players = (1..30).map { PlayerId(UUID(0, it.toLong())) }
    val start = Instant.parse("2026-01-15T13:00:00Z").toEpochMilli()
    val end = Instant.parse("2026-01-15T20:00:00Z").toEpochMilli()
    val config = SvoVelocityConfig(voting = VotingConfig(presets = listOf("c", "a"))).validated()
    val flow = PublicFlow(config, Random(123))
    fun fails(block: () -> Unit) = check(runCatching(block).isFailure)
    fun tick(time: Long) = flow.tick(time, testCatalog, testPresets)
    fun enroll(n: Int, time: Long) {
        players.take(n).forEach { flow.setReady(it, true, time); tick(time) }
    }
    check(!flow.enabled(start-1) && flow.enabled(start) && flow.enabled(end-1) && !flow.enabled(end))
    fails { enroll(1, start-1) }
    enroll(9, start)
    enroll(9, start)
    check(flow.phase == LOBBY && flow.ready.size == 9)
    enroll(10, start)
    val vote = checkNotNull(flow.ballot)
    val me = players.first()
    check(flow.state(me, start).options.map { it.id } == listOf("c", "a"))
    check(flow.state(players.last(), start).options.isEmpty())
    fails { flow.cast(players.last(), vote.id, "a", start) }
    fails { flow.cast(me, "old", "c", start) }
    fails { flow.cast(me, vote.id, "d", start) }
    flow.cast(me, vote.id, "c", start)
    flow.cast(me, vote.id, "a", start)
    flow.cast(players[9], vote.id, "c", start)
    players.slice(8..9).forEach { flow.setReady(it, false, start) }
    check(flow.ballot!!.votes == mapOf(me to "a"))
    flow.config = config.copy(voting = VotingConfig(17, listOf("b", "c")),
        publicGames = PublicGames(6), schedule = PublicSchedule(close = "21:30")).validated()
    tick(start+17_000)
    check(flow.state(me, start).options.map { it.id } == listOf("c", "a"))
    tick(start+30_000)
    check(flow.phase == DRAFT && flow.draft!!.source == "a")
    val draft = flow.draft!!.distribute(flow.ready, mapOf(me to "S", players.last() to "S"))
    val spec = draft.boot(UUID.randomUUID(), testCatalog)
    check(spec.roster.participants().toSet() == players.take(8).toSet())
    check(spec.ruleOverrides()["scoreLimit"] == JsonPrimitive(600))
    flow.draft = draft.copy(public = false)
    check(LobbyAction.READY in flow.state(me, start).actions)
    check(LobbyAction.READY !in flow.state(players.last(), start).actions)
    flow.setReady(me, false, start)
    check(me !in flow.draft!!.roster.participants())
    fails { flow.setReady(me, true, start) }
    flow.draft = draft
    flow.matchId = spec.matchId
    flow.phase = STARTING
    flow.allowLateJoin = true
    check(flow.state(me, start).committed)
    fails { flow.setReady(me, false, start) }
    flow.phase = IN_GAME
    tick(end)
    check(flow.phase == IN_GAME && LobbyAction.JOIN in flow.state(players.last(), end).actions)
    flow.draft = draft.copy(public = false)
    check(flow.state(players.last(), end).match == null && LobbyAction.JOIN !in flow.state(players.last(), end).actions)
    flow.clear()
    tick(start)
    check(flow.phase == LOBBY && flow.ready.isEmpty())
    val cutoff = end - 90*60_000
    enroll(5, cutoff-17_000)
    check(flow.phase == LOBBY)
    enroll(6, cutoff-17_000)
    check(flow.ballot!!.options.keys.toList() == listOf("b", "c") && flow.ballot!!.until == cutoff)
    tick(cutoff)
    check(flow.phase == LOBBY && flow.draft == null && flow.ready.isEmpty())
    flow.openVote(end, testPresets, testCatalog, true)
    flow.closeVote(end, testCatalog, "c")
    val ctf = flow.draft!!.assign(me, "attack").assign(me, "defense")
    check(ctf.boot(UUID.randomUUID(), testCatalog).roster.participants() == listOf(me))
    check(!ctf.public && ctf.autoStartMs == null)
    val rules = testCatalog.installedModes.first().rules
    check(rules[1].parse("5m").int == 300 && rules.last().parse("TIME").content == "time")
    check("points" in rules.last().completions())
    fails { rules[1].parse("1.2s") }
    fails { rules[0].parse("0") }
    fails { rules[2].parse("unknown") }
    fails { testPresets.getValue("a").copy(teams=3).effective(testCatalog) }
    fails { config.copy(voting = VotingConfig(1, listOf("a","a"))).validated() }
    fails { config.copy(timeouts = config.timeouts.copy(changePlayerSeconds = 0)).validated() }
    println("PASS public roster, clock boundaries, vote snapshot, late join, rule schema and manual CTF")
}
