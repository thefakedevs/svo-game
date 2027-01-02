package dev.svocraft.test

import kotlinx.serialization.json.Json
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.velocity.TeamLabel
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.velocity.backend.*
import ru.lavafrai.svogame.velocity.matchmaking.Matchmaker as mm
import java.util.UUID
import kotlin.random.Random

private fun distribute(count: Int, lobby: List<PlayerId>, observers: List<PlayerId>, membership: Map<PlayerId, String>,
        random: Random = Random.Default, fixed: Map<PlayerId, String> = emptyMap()) =
    mm.distributeSides(TriggerSides.roster(count).sides, lobby, observers, membership, random, fixed)
        .also(TriggerSides::validate)

private fun triggerDraft(roster: MatchRoster) = ru.lavafrai.svogame.velocity.match.Draft(
    testPresets.getValue(if (roster.sides.size == 2) "a" else "b"), roster = roster)

private fun rotate(roster: MatchRoster) = triggerDraft(roster).rotate().roster
private fun boot(roster: MatchRoster) = triggerDraft(roster).boot(UUID.randomUUID(), testCatalog)

fun main() {
    testReportService()
    testReportHttpClient()
    testPunishmentApi()
    testReportLateTick()
    testReportFollowUp()
    testReportRecordingIntegration()
    testReportArchiveWorker()
    testReportArchiveClient()
    testReportFollowupDefects()
    testLittleMiceWrapper()
    testVoiceSquads()
    testPresetPictures()
    testPublicFlow()
    testMenu()
    testBalance()
    val population = (1..45).map { PlayerId(UUID(0, it.toLong())) }
    val member = population.first()
    fun label(roster: MatchRoster? = null) = TeamLabel.resolve(member, roster)
    check(label().color == NamedTextColor.WHITE)
    val ctf = ru.lavafrai.svogame.velocity.match.Draft.from(testPresets.getValue("c"), testCatalog)
        .assign(member, "attack")
    check(label(ctf.roster).nickname("Pilot").color() == NamedTextColor.RED)
    check(label(ctf.rotate().roster).color == NamedTextColor.BLUE)
    check(label(ctf.assign(member, "spectators").roster).color == NamedTextColor.GRAY)
    val empty = distribute(3, emptyList(), emptyList(), emptyMap())
    check(label(empty).color == NamedTextColor.WHITE)
    val draft = TriggerSides.assign(empty, member, "blue")
    check(label(draft).color == NamedTextColor.BLUE)
    check(label(rotate(draft)).color == NamedTextColor.RED)
    check(label(rotate(rotate(draft))).color == NamedTextColor.GREEN)
    check(label(TriggerSides.assign(draft, member, TriggerSides.OBSERVER)).color == NamedTextColor.GRAY)
    check(label().color == NamedTextColor.WHITE)
    val rng = Random(5468)
    var cases = 0
    for (count in 2..3) for (size in 1..40) repeat(50) {
        val lobby = population.take(size)
        val observers = lobby.filter { rng.nextInt(16) == 0 }
        val groups = population.filter { rng.nextBoolean() }.associateWith { "s" + rng.nextInt(9) }
        val result = distribute(count, lobby + lobby, observers, groups, rng)
        check(result.sides.size == count)
        check(result.spectators == observers)
        check(result.participants().toSet() == lobby.toSet())
        check(result.participants().size == lobby.size)
        var rotated = result
        repeat(count) {
            val after = rotate(rotated)
            check(after.spectators == observers)
            rotated.sides.forEachIndexed { index, side ->
                val target = after.sides[(index + 1) % count]
                check(target.players == side.players && target.squads == side.squads)
            }
            rotated = after
        }
        check(rotated == result)
        val forced = lobby.filter { rng.nextBoolean() }.associateWith {
            (result.sides.map { side -> side.id } + TriggerSides.OBSERVER).random(rng)
        }
        val revised = distribute(count, lobby, observers, groups, rng, forced)
        check(revised.participants().size == lobby.size)
        for ((id, side) in forced) check((revised.sideOf(id.uuid) ?: TriggerSides.OBSERVER) == side)
        val split = mm.broken(revised, groups)
        check(revised.sides.flatMap { it.squads.keys }.none { it in split })
        val playing = lobby - observers.toSet()
        val bySquad = playing.filter { it in groups }.groupBy { groups.getValue(it) }
        check(bySquad == result.sides.flatMap { it.squads.entries }.associate { it.key to it.value })
        val counts = result.sides.map { it.players.size }
        check(counts.max() - counts.min() <= (bySquad.values.maxOfOrNull { it.size } ?: 1))
        if (counts.sum() > 0) {
            val boot = boot(result)
            check(Json.decodeFromString<MatchBootSpec>(Json.encodeToString(boot)) == boot)
        } else check(runCatching { boot(result) }.isFailure)
        cases++
    }
    for (count in 2..3) {
        val solo = population.first()
        val spec = boot(distribute(count, listOf(solo), emptyList(), emptyMap()))
        check(spec.roster.sides.size == count && spec.roster.sideOf(solo.uuid) == "blue")
        val observers = distribute(count, listOf(solo), listOf(solo), emptyMap())
        check(runCatching { boot(observers) }.isFailure)
        check(runCatching { boot(TriggerSides.roster(count)) }.isFailure)
    }
    fun squad(id: String) = SquadByUsersResponse(SquadDto(id, "Unit", "u", 3, 5),
        listOf(population[0], population[1], population.last()).map { SquadUserDto(it.uuid.toString(), "p") })
    val players = population.take(10)
    val membership = mm.membership(players, listOf(squad("A")))
    check(membership.keys == population.take(2).toSet())
    check(runCatching { mm.membership(players, listOf(squad("A"), squad("B"))) }.isFailure)
    val pins = mapOf(players[0] to "red", players[5] to TriggerSides.OBSERVER)
    val pinned = distribute(3, players, emptyList(), membership, rng, pins)
    check(pinned.sideOf(players[1].uuid) == "red" && pinned.spectators == listOf(players[5]))
    val divided = distribute(3, players, emptyList(), membership, rng, pins + (players[1] to "green"))
    check(divided.sideOf(players[0].uuid) == "red" && divided.sideOf(players[1].uuid) == "green")
    check(mm.broken(divided, membership) == setOf("A") && divided.sides.none { "A" in it.squads })
    val rejoined = mm.groupSides(TriggerSides.assign(divided, players[1], "red"), membership)
    check(rejoined.sides.single { it.id == "red" }.squads["A"]?.toSet() == membership.keys)
    val expanded = membership + (players[2] to "A")
    val split = distribute(3, players.take(3), emptyList(), expanded, rng, pins + (players[1] to "green"))
    check(split.sideOf(players[2].uuid) == "blue")
    check(runCatching { distribute(2, players, emptyList(), membership, rng, pins + (players[6] to "green")) }.isFailure)
    val roster = distribute(2, players, listOf(population[8]), membership, rng)
    val team = roster.sides.single { "A" in it.squads }.id
    val other = roster.sides.single { it.id != team }.id
    val late = population[17]
    val id = UUID.randomUUID()
    val smaller = mm.request(roster, id, late, "late", "auto", false, "A")
    check(smaller.sideId == other && smaller.squadId == null)
    val tied = TriggerSides.assign(roster, population[18], other)
    val req = mm.request(tied, id, late, "late", "auto", false, "A")
    check(req.sideId == team && req.squadId == "A" && req.matchId == id.toString())
    val override = mm.request(roster, id, late, "late", other, false, "A")
    check(override.sideId == other && override.squadId == null)
    check(runCatching { mm.request(roster, id, late, "late", "green", false, null) }.isFailure)
    check(runCatching { mm.request(roster, id, late, "late", other, true, null) }.isFailure)
    val joined = TriggerSides.assign(tied, late, team, req.squadId)
    check(TriggerSides.assign(joined, late, team) == joined)
    val transferred = TriggerSides.assign(joined, late, other)
    check(transferred.sideOf(late.uuid) == other)
    check(transferred.sides.single { it.id == team }.squads["A"] == population.take(2))
    check(TriggerSides.assign(transferred, late, TriggerSides.OBSERVER).spectators.contains(late))
    println("PASS $cases lobby assignments, 1..40 players, whole squads, observers, auto, individual transfer, JSON")
}
