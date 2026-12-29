package dev.svocraft.test

import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.configs.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.match.ServerPhase.*
import ru.lavafrai.svogame.velocity.match.*
import ru.lavafrai.svogame.velocity.matchmaking.*
import java.util.UUID
import kotlin.random.Random

private fun player(n: Int) = PlayerId(UUID(0L, n.toLong()))

private fun roster(vararg sizes: Int): MatchRoster {
    var p = 0
    return MatchRoster(TriggerSides.roster(sizes.size).sides.mapIndexed { i, side ->
        side.copy(players = List(sizes[i]) { player(++p) })
    })
}

private fun repeated(roster: MatchRoster, history: Map<String, String>): Int = roster.sides.sumOf { side ->
    side.players.mapNotNull { history[it.uuid.toString()] }.groupingBy { it }.eachCount().values.sumOf { it*(it-1)/2 }
}

/** Compare a mix of locked players, squads and solos with an exhaustive small-instance oracle. */
private fun checkPacking(random: Random) {
    repeat(600) { i ->
        val sides = TriggerSides.roster(2 + i%2).sides
        val pinned = sides.flatMap { side -> List(random.nextInt(5)) { side.id } }
            .mapIndexed { n, id -> player(n+1) to id }.toMap()
        val sizes = List(random.nextInt(1, 8)) { random.nextInt(1, 6) }
        val population = (1..(pinned.size + sizes.sum())).map(::player)
        val members = buildMap {
            var n = pinned.size
            for ((g, size) in sizes.withIndex()) repeat(size) {
                val p = population[n++]
                if (size > 1) put(p, "group$g")
            }
        }
        val previous = population.associate { it.uuid.toString() to random.nextInt(3).toString() }
        val result = Matchmaker.distributeSides(sides, population, emptyList(), members, random, pinned, previous)
        TriggerSides.validate(result)
        check(result.participants().toSet() == population.toSet())
        check(Matchmaker.broken(result, members).isEmpty())
        check(pinned.all { (p, side) -> result.sideOf(p.uuid) == side })
        val counts = IntArray(sides.size) { i -> pinned.values.count { it == sides[i].id } }
        fun best(k: Int): Int {
            if (k == sizes.size) return counts.max() - counts.min()
            var gap = Int.MAX_VALUE
            for (s in counts.indices) {
                counts[s] += sizes[k]
                gap = minOf(gap, best(k+1))
                counts[s] -= sizes[k]
            }
            return gap
        }
        val actual = result.sides.map { it.players.size }
        check(actual.max() - actual.min() == best(0)) { "Sizes $sizes pinned $pinned gave $actual" }
    }
}

/** With individual players only, each former team can be split as evenly as possible. */
private fun checkSoloRotation(random: Random) {
    repeat(1000) { i ->
        val former = List(random.nextInt(2, 4)) { random.nextInt(1, 16) }
        val previous = roster(*former.toIntArray()).fighterTeams()
        val n = 2 + i%2
        val players = (1..(former.sum() + random.nextInt(5))).map(::player)
        val result = Matchmaker.distributeSides(TriggerSides.roster(n).sides, players, emptyList(),
            emptyMap(), random, emptyMap(), previous)
        val lowerBound = former.sumOf { count ->
            val q = count/n
            n*q*(q-1)/2 + (count%n)*q
        }
        check(repeated(result,previous) == lowerBound) { "$former to $n should have $lowerBound repeated pairs" }
    }
}

fun testBalance() {
    checkPacking(Random(177))
    checkSoloRotation(Random(185))
    println("PASS 600 distributions against exhaustive search, 1000 solo rotations against the lower bound")
    val old = SvoVelocityConfig()
    check(!old.balance.shuffleBetweenMatches)
    check(Json.decodeFromString<SvoVelocityConfig>("{}").validated().balance == old.balance)
    check(runCatching { old.copy(balance = BalanceConfig(true, -1)).validated() }.isFailure)
    check(old.copy(balance = BalanceConfig(true, 0)).validated().balance.reconnectGraceSeconds == 0)
    val population = (1..45).map(::player)
    val rng = Random(5468)
    fun split(preset: String, players: Int, previous: MatchRoster, groups: Map<PlayerId, String> = emptyMap()) =
        Draft.from(testPresets.getValue(preset), testCatalog)
            .distribute(population.take(players), groups, previous = previous.fighterTeams(), random = rng).roster

    // Aggregate transitions from the two changes of map on 27 December. No real player IDs.
    for ((history, preset, n) in listOf(Triple(roster(14, 13), "b", 29),
            Triple(roster(7, 7, 7), "a", 23), Triple(roster(5, 5), "c", 10))) {
        val expected = when (n) { 29 -> 48; 23 -> 27; else -> 8 }
        repeat(100) {
            val result = split(preset, n, history)
            val counts = result.sides.map { it.players.size }
            check(counts.max() - counts.min() <= 1 && counts.sum() == n)
            check(repeated(result, history.fighterTeams()) == expected) { "Repeated pairs for $n: $result" }
        }
    }
    val formerly = roster(15, 15)
    val weighted = buildMap {
        var offset = 0
        for (size in listOf(8, 7, 6, 5, 4)) repeat(size) { put(population[offset++], "S$size") }
    }
    // Largest-first alone gives 17/13, but 8+7 vs 6+5+4 requires no squad to be split.
    val packed = split("c", 30, formerly, weighted)
    check(packed.sides.all { it.players.size == 15 } && Matchmaker.broken(packed, weighted).isEmpty())
    val pins = Draft.from(testPresets.getValue("b"), testCatalog).assign(player(1), "green", true)
        .assign(player(11), OBSERVERS, true)
    val squad = population.take(3).associateWith { "A" }
    val next = pins.distribute(population.take(11), squad, reroll = true, previous = formerly.fighterTeams())
    check(next.roster.spectators == listOf(player(11)))
    check(next.roster.sides.single { it.id == "green" }.squads["A"]?.toSet() == squad.keys)
    check(next.roster.sides.map { it.players.size }.sorted() == listOf(3,3,4))
    check(next.distribute(next.roster.participants(), squad, previous = formerly.fighterTeams()) == next)
    check(next.distribute(population.take(11), squad, previous = formerly.fighterTeams())
        .roster.fighterTeams() == next.roster.fighterTeams())

    fun allowed(vararg n: Int) = JoinBalance.from(roster(*n)).allowed
    check(allowed(7, 11, 11) == listOf("blue"))
    check(allowed(9, 9, 10) == listOf("blue", "red"))
    check(allowed(12, 11) == listOf("red"))
    check(allowed(0, 0, 0) == listOf("blue", "red", "green"))
    val group = Matchmaker.groupSides(roster(2, 1, 1), mapOf(player(1) to "A"))
    fun request(team: String, public: Boolean = true) = Matchmaker.request(group, null, player(8),
        "new", team, false, "A", publicJoin = public)
    for (name in listOf("blue", OBSERVERS, "attack", "")) check(runCatching { request(name) }.isFailure)
    check(request("blue", false).sideId == "blue")
    check(request("red").sideId == "red" && request("green").squadId == null)
    repeat(20) {
        val add = request("auto")
        check(add.sideId in listOf("red", "green") && add.squadId == null)
        val changed = TriggerSides.assign(group, player(8), add.sideId!!)
        val remaining = JoinBalance.from(changed)
        check(remaining.allowed.size == 1 && add.sideId !in remaining.allowed)
        check(runCatching { remaining.choose(null, add.sideId) }.isFailure)
    }

    val settings = old.copy(balance = BalanceConfig(true, 150), voting = VotingConfig(presets = listOf("a")))
    val auto = PublicFlow(settings, rng)
    auto.manualOpen = true
    auto.previousTeams = roster(5, 5).fighterTeams()
    population.take(10).forEach { auto.setReady(it, true, 0) }
    auto.openVote(0, testPresets, testCatalog, false)
    auto.closeVote(1, testCatalog)
    auto.fillDraft { emptyMap() }
    val first = auto.draft!!.roster
    check(repeated(first, auto.previousTeams) == 8)
    auto.fillDraft { error("Repeated tick should preserve the assignments") }
    val left = first.sides.first().players.take(2)
    left.forEach { auto.setReady(it, false, 2) }
    auto.fillDraft { emptyMap() }
    val after = auto.draft!!.roster
    check(after.sides.all { it.players.size == 4 } && after.participants().none { it in left })
    auto.keepAdminAssignments()
    after.sides.first().players.take(2).forEach { auto.setReady(it, false, 3) }
    auto.fillDraft { error("A manual roster must stay intact") }
    check(auto.draft!!.roster.sides.map { it.players.size } == listOf(2, 4))
    auto.clear()
    check(auto.ready.isEmpty() && auto.previousTeams.size == 10)

    val flow = PublicFlow(settings)
    flow.allowLateJoin = true
    flow.draft = Draft.from(testPresets.getValue("b"), testCatalog).copy(public = true, roster = group)
    flow.phase = STARTING
    check(flow.state(player(8), 0).joinableTeams.isEmpty())
    flow.phase = IN_GAME
    val online = setOf(player(3), player(4))
    check(flow.observeConnections(online, 1000))
    check(!flow.observeConnections(online, 150999))
    check(flow.state(player(8), 150999).joinableTeams == listOf("red", "green"))
    val saved = SessionRecord(IN_GAME, draft = flow.draft, offlineSince = flow.offlineSince,
        previousTeams = formerly.fighterTeams())
    val restored = Json.decodeFromString<SessionRecord>(Json.encodeToString(saved))
    check(restored == saved && Json.decodeFromString<SessionRecord>("""{"phase":"LOBBY"}""").offlineSince.isEmpty())
    val expired = flow.state(player(8), 151000)
    check(expired.joinableTeams == listOf("blue") && expired.balanceSizes["blue"] == 0 && expired.teamSizes["blue"] == 2)
    check(flow.observeConnections(online + player(1), 151001))
    val back = flow.state(player(1), 151001)
    check(back.committed && back.team == "blue" && back.joinableTeams.isEmpty() && back.balanceSizes["blue"] == 1)
    check(flow.state(player(8), 151001).joinableTeams.size == 3)
    flow.draft = flow.draft!!.copy(public = false)
    val hidden = flow.state(player(8), 151001)
    check(hidden.teamSizes.isEmpty() && hidden.balanceSizes.isEmpty() && hidden.joinableTeams.isEmpty())
    flow.clear()
    check(flow.offlineSince.isEmpty())
    println("PASS optimal team sizes, 300 historical and CTF rotations, pins, squads, fresh JOIN, reconnect and recovery")
}
