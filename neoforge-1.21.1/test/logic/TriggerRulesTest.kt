package dev.svocraft.test

import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import ru.lavafrai.svogame.gameMod.trigger.*
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.match.*
import java.util.UUID
import kotlin.math.*
import kotlin.random.Random

private val rules = TriggerRules(preparationSeconds = 0)
private fun round(rules: TriggerRules = dev.svocraft.test.rules) = TriggerRound(
    rules, linkedMapOf("red" to 0, "blue" to 0, "green" to 0), TriggerPosition(0.0, 0.0))
private val blue = mapOf("blue" to 4, "red" to 3, "green" to 2)
private val tie = mapOf("blue" to 4, "red" to 4, "green" to 1)
private val empty = mapOf("blue" to 0, "red" to 0, "green" to 0)
private val red = mapOf("blue" to 1, "red" to 2, "green" to 1)

private fun scoring() {
    check(rules.scoreLimit == 600)
    check(Json.decodeFromString<TriggerRules>("{}").scoreLimit == 600)
    check(Json.decodeFromString<TriggerRules>("""{"scoreLimit":1000}""").scoreLimit == 1000)
    check(rules.timeoutSeconds == 7200 && rules.pointSeconds == 2 && rules.payoutSeconds == 20)
    val timer = round(rules.copy(preparationSeconds = 300))
    check(timer.timerVisible && timer.preparing && timer.remaining == 300 * SECOND)
    timer.preparationLeft = 0
    check(!timer.timerVisible)
    timer.ticks = (7200 - 900) * SECOND - 1
    check(!timer.timerVisible)
    timer.scoreTick(empty)
    check(timer.timerVisible && timer.remaining == 900 * SECOND)
    timer.ticks = 7200 * SECOND - 1
    check(timer.timerVisible)
    println("PASS timer: preparation, 120:00 hidden, last 15:00 inclusive")
    val r = round()
    repeat(39) { check(r.scoreTick(red) == null) }
    check(r.scores.values.sum() == 0)
    check(r.scoreTick(blue) == null && r.scores.getValue("blue") == 1)
    for (counts in listOf(tie, empty)) repeat(40) { check(r.scoreTick(counts) == null) }
    check(r.scores.values.sum() == 1)
    repeat(40) { check(r.scoreTick(red) == null) }
    check(r.scores.getValue("red") == 1)
    val winner = round()
    repeat(20 * 60 * SECOND - 1) { check(winner.scoreTick(blue) == null) }
    check(winner.scores["blue"] == 599)
    check(winner.scoreTick(blue) == MatchResult("blue", mapOf("blue" to 600, "red" to 0, "green" to 0), "limit"))
    val tied = round()
    tied.scores["blue"] = 599
    repeat(79) { check(tied.scoreTick(tie) == null) }
    check(tied.scores["blue"] == 599 && tied.scoreTick(blue)?.winnerId == "blue")
    val last = round(rules.copy(timeoutSeconds = 2, scoreLimit = 1))
    repeat(39) { last.scoreTick(tie) }
    check(last.scoreTick(red)?.reason == "limit")
    val time = round()
    repeat(144000 - 1) { check(time.scoreTick(if (it < 40) red else tie) == null) }
    check(time.scoreTick(tie)?.winnerId == "red")
    val draw = round(rules.copy(timeoutSeconds = 4))
    repeat(79) { draw.scoreTick(if (it < 40) blue else red) }
    val result = checkNotNull(draw.scoreTick(red))
    check(result.reason == "timeout" && result.winnerId == null)
    // All count triples, including a tie between the trailing sides.
    for (b in 0..15) for (a in 0..15) for (c in 0..15) {
        val game = round()
        game.ticks = 39
        game.scoreTick(mapOf("blue" to b, "red" to a, "green" to c))
        check(game.scores == mapOf("blue" to if (b>a && b>c) 1 else 0,
            "red" to if (a>b && a>c) 1 else 0, "green" to if (c>b && c>a) 1 else 0))
    }
    println("PASS scores: 4096 count triples, 40th tick, 600 win at 20 min, 120 min timeout, simultaneous limit / timeout")
}

private fun money() {
    val player = TriggerPresence()
    val paid = mutableListOf<Boolean>()
    fun enter(ticks: Int, high: Boolean) = repeat(ticks) {
        player.inside("red", high, 400)?.let(paid::add)
    }
    check(player.zone == TriggerZone.OUTSIDE)
    enter(399, true)
    check(player.zone == TriggerZone.TRIGGER)
    player.interrupt()
    check(player.zone == TriggerZone.OUTSIDE)
    enter(1, true)
    check(paid.isEmpty())
    enter(399, true)
    check(player.zone == TriggerZone.TRIGGER) // a payment must never flash the frame off
    enter(399, true)
    enter(1, false)
    check(player.zone == TriggerZone.HOT)
    enter(160, false)
    enter(140, true)
    enter(100, false)
    enter(300, false)
    enter(500, true)
    check(paid == listOf(true, false, false, false, true))
    check(player.bySide["red"] == SidePresence(399 + 400 + 399 + 140 + 500, 1 + 160 + 100 + 300))
    val r = round()
    r.presence["id"] = player
    enter(399, false)
    val copy = Json.decodeFromString<TriggerRound>(Json.encodeToString(r))
    val restored = copy.presence.getValue("id")
    check(restored.zone == TriggerZone.OUTSIDE)
    check(restored.inside("red", true, 400) == false)
    check(restored.zone == TriggerZone.TRIGGER) // mixed interval, now inside the objective
    check(restored.inside("red", true, 400) == null)
    restored.interrupt()
    repeat(400) { check(restored.inside("green", true, 400) == if (it == 399) true else null) }
    check(restored.bySide["green"] == SidePresence(400, 0))
    println("PASS payments: interruption on tick 399, mixed rates, partial interval restore, side stats")
}

private fun timedMotion() {
    val map = TriggerMap(0.0, 0.0, emptyMap(), pauseSeconds = 300, travelSeconds = 120)
    val pauseTicks = map.pauseSeconds * SECOND
    val travelTicks = map.travelSeconds * SECOND
    val random = Random(23)
    var p = TriggerPosition.atStart(map)
    repeat(40) {
        check(p.shift(map) == TriggerShift(false, 300))
        val start = p.copy()
        repeat(pauseTicks) { tick ->
            p.move(map, random)
            check(p.x == start.x && p.z == start.z && p.waitTicks == pauseTicks - 1 - tick)
            if (tick == 30) p = Json.decodeFromString(Json.encodeToString(p))
            val shift = checkNotNull(p.shift(map))
            val left = pauseTicks - tick - 1
            check(shift.warning == (left in 1..30 * SECOND))
            if (left > 0) check(!shift.moving && shift.seconds == ceil(left / 20.0).toInt())
            else check(shift == TriggerShift(true, 120))
        }
        p.move(map, random)
        check(p.shift(map) == TriggerShift(true, 120))
        val dx = p.x - start.x
        val dz = p.z - start.z
        check(hypot(dx, dz) > 0.0)
        for (tick in 2..travelTicks) {
            if (tick % 431 == 0) p = Json.decodeFromString(Json.encodeToString(p))
            p.move(map, random)
            check(abs(p.x) <= 80 && abs(p.z) <= 80)
            check(abs(p.x - start.x - dx * tick) < 1e-8 && abs(p.z - start.z - dz * tick) < 1e-8)
            check(p.waitTicks == if (tick < travelTicks) 0 else pauseTicks)
            val shift = checkNotNull(p.shift(map))
            check(!shift.warning)
            if (tick < travelTicks) check(shift.moving && shift.seconds == ceil((travelTicks - tick) / 20.0).toInt())
            else check(shift == TriggerShift(false, 300))
        }
    }
    val old = Json.decodeFromString<TriggerPosition>("""{"x":4.0,"z":0.0,"targetX":16.0}""")
    check(old.shift(map) == TriggerShift(true, 120))
    check(old.shift(map.copy(travelSeconds = 0, speed = 5.0)) == TriggerShift(true, 3))
    check(old.shift(map.copy(pauseSeconds = 0)) == null)
    check(TriggerPosition.atStart(map.copy(pauseSeconds = 30)).shift(map)?.warning == true)
    repeat(travelTicks / 2) { old.move(map, random) }
    check(abs(old.x - 10.0) < 1e-8)
    check(old.shift(map) == TriggerShift(true, 60))
    repeat(travelTicks / 2) { old.move(map, random) }
    check(old.x == 16.0 && old.waitTicks == pauseTicks)
    println("PASS 40 legs, 300s rest including the centre, 120s per destination, restored in transit")
}

private fun geometry() {
    val p = TriggerPosition(0.0, 0.0)
    val random = Random(23)
    val map = TriggerMap(0.0, 0.0, emptyMap(), speed = 37.0, pauseSeconds = 1, travelSeconds = 0)
    check(p.contains(map, 20.0, -20.0) && !p.contains(map, 20.0001, -20.0))
    check(map.insideArea(-100.0, 100.0) && !map.insideArea(-100.001, 100.0))
    var arrived = 0
    var exits = 0
    var prevInside = true
    repeat(150000) {
        val prev = p.copy()
        p.move(map, random)
        val d = hypot(p.x - prev.x, p.z - prev.z)
        check(abs(p.x) <= 80 && abs(p.z) <= 80)
        when {
            prev.waitTicks > 0 -> check(d == 0.0 && p.waitTicks == prev.waitTicks - 1)
            p.waitTicks > 0 -> { check(d <= map.speed / SECOND + 1e-10 && p.waitTicks == 20); arrived++ }
            else -> check(abs(d - map.speed / SECOND) < 1e-10)
        }
        val inside = p.contains(map, 0.0, 0.0)
        if (!inside && prevInside) exits++
        prevInside = inside
        if (it % 29 == 0) check(Json.decodeFromString<TriggerPosition>(Json.encodeToString(p)) == p)
    }
    check(arrived > 100 && exits > 30)
    println("PASS motion: $arrived destinations and $exits crossings, speed, exact pause, edges, serialization")
}

private fun mapsAndRosters() {
    val area = AABB("overworld", -500,-64,-500,499,319,499)
    val a = Coordinates("overworld",250,70,0)
    val b = a.copy(x = -250)
    val map = TriggerMap(0.0,0.0,mapOf("red" to a, "blue" to b))
    val info = MapInfoResult.Success("test","","",a,b,attackRespawnZone = area,bounds = area,trigger = map)
    val roster = TriggerSides.roster(2)
    fun invalid(i: MapInfoResult.Success) = check(runCatching { validateTriggerMap(i,roster) }.isFailure)
    check(validateTriggerMap(info,roster) == map)
    val blueBase = area.copy(x1 = -270, x2 = -230, z1 = -20, z2 = 20)
    val oneBase = info.copy(teamZones = mapOf("blue" to TeamZones(preparationZones = listOf(blueBase))))
    check(validateTriggerMap(oneBase, roster) == map)
    check(oneBase.violation("red", "overworld", 0.5, 65.0, 0.5, false, true) == null)
    check(oneBase.violation("blue", "overworld", 0.5, 65.0, 0.5, false, true) != null)
    check(oneBase.violation("blue", "overworld", 0.5, 65.0, 0.5, false, false) == null)
    invalid(info.copy(teamZones = mapOf("red" to TeamZones(preparationZones = listOf(blueBase)))))
    invalid(info.copy(trigger = map.copy(speed = 0.0)))
    invalid(info.copy(trigger = map.copy(travelSeconds = -1)))
    invalid(info.copy(trigger = map.copy(travelSeconds = 86401)))
    invalid(info.copy(trigger = map.copy(triggerSize = 200.0)))
    invalid(info.copy(trigger = map.copy(centerX = 400.0)))
    invalid(info.copy(safezones = listOf(area.copy(x1 = 100))))
    invalid(info.copy(teamZones = mapOf("blue" to TeamZones(forbiddenZones = listOf(area.copy(x1 = 0))))))
    val left = area.copy(x2 = -1)
    val right = area.copy(x1 = 0)
    fun split(box: AABB) = info.copy(teamZones = mapOf("red" to TeamZones(bounds = listOf(left, box))))
    validateTriggerMap(split(right), roster)
    invalid(split(right.copy(x1 = 1)))
    check(runCatching { validateTriggerMap(info, TriggerSides.roster(3)) }.isFailure)
    val one = PlayerId(UUID.randomUUID())
    val two = PlayerId(UUID.randomUUID())
    val first = TriggerSides.assign(roster,one,"blue","A")
    val second = TriggerSides.assign(first,two,"blue","A")
    check(runCatching { TriggerSides.assign(second,two,"red","A") }.isFailure)
    val third = TriggerSides.assign(second,two,"red")
    check(third.sideOf(two.uuid) == "red" && third.sides.first().squads["A"] == listOf(one))
    check(runCatching { TriggerSides.validate(third.copy(spectators = listOf(one))) }.isFailure)
    check(TriggerSides.assign(third,one,TriggerSides.OBSERVER).sideOf(one.uuid) == null)
    println("PASS map and roster: split bounds, exclusions, bad settings, squads, duplicates, transfer")
}

/** Full-duration deterministic simulation. Reload the serialized round 240 times. */
private fun simulatedMatch() {
    // Keep the old explicit limit to exercise all 120 minutes and 240 restores.
    var game = round(rules.copy(scoreLimit = 1000))
    val roster = (1..40).map { "player-$it" }
    val rng = Random(21)
    val map = TriggerMap(0.0, 0.0, emptyMap())
    val teams = listOf("blue", "red", "green")
    val counts = teams.associateWithTo(linkedMapOf()) { 0 }
    val totals = IntArray(40)
    val records = IntArray(40)
    val high = BooleanArray(40) { true }
    val quotes = Json { encodeDefaults = true }
    val won = mutableMapOf("blue" to 0, "red" to 0, "green" to 0)
    var payouts = 0
    var best: MatchResult? = null
    for (tick in 1..144000) {
        check(best == null)
        game.position.move(map, rng)
        counts.replaceAll { _, _ -> 0 }
        // Fifteen-second holds separated by tie/absence windows.
        val leader = tick / 300 % 5
        for ((i, player) in roster.withIndex()) {
            val side = i % 3
            val key = teams[side]
            val active = i < 36 && (i < 9 || tick % (1000 + i) > 10)
            val inside = active && (i < 6 || (i in 6..8 && side == leader))
            val time = game.presence.getOrPut(player) { TriggerPresence() }
            if (!active) {
                records[i] = 0
                high[i] = true
                time.interrupt()
                continue
            }
            if (inside) counts[key] = counts.getValue(key) + 1
            high[i] = high[i] && inside
            totals[i]++
            val expected = if (++records[i] == 400) high[i] else null
            check(time.inside(key, inside, 400) == expected)
            if (expected != null) {
                payouts++
                high[i] = true
                records[i] = 0
            }
        }
        if (tick % 40 == 0 && leader < 3) {
            val team = teams[leader]
            won[team] = won.getValue(team) + 1
        }
        best = game.scoreTick(counts)
        check(game.scores == won)
        if (tick % 600 == 0) game = quotes.decodeFromString<TriggerRound>(quotes.encodeToString(game))
    }
    for ((i, player) in roster.withIndex()) {
        val stats = game.presence.getValue(player).bySide
        check(stats.values.sumOf { it.triggerTicks + it.outerTicks } == totals[i])
    }
    check(best?.reason == "timeout" && best.scores == won)
    println("PASS 40 simulated players x 144000 ticks, 240 restores, $payouts personal awards, $best")
}

fun main() {
    simulatedMatch()
    scoring()
    money()
    timedMotion()
    geometry()
    mapsAndRosters()
}
