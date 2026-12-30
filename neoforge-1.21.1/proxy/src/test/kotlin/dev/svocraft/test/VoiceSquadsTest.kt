package dev.svocraft.test

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.redis.VoiceSquads
import ru.lavafrai.svogame.velocity.backend.SquadDirectory
import ru.lavafrai.svogame.velocity.backend.SquadByUsersResponse
import ru.lavafrai.svogame.velocity.backend.SquadDto
import ru.lavafrai.svogame.velocity.backend.SquadUserDto
import ru.lavafrai.svogame.velocity.match.*
import ru.lavafrai.svogame.velocity.matchmaking.Matchmaker
import java.util.UUID

internal fun testVoiceSquads() {
    val players = (1L..8L).map { PlayerId(UUID(0, it)) }
    val first = players[0].uuid
    val late = players[1].uuid
    fun row(id: String, user: UUID) = SquadByUsersResponse(
        SquadDto(id, "Same display name", first.toString(), 2, 4), listOf(SquadUserDto(user.toString(), "Pilot")))
    val joined = SquadDirectory().updated(setOf(late), listOf(row("A", late)))
    val batch = joined.updated(setOf(first), listOf(row("A", first)))
    check(batch.byUser == mapOf(first to "A", late to "A") && batch.rows.single().matchedUsers.size == 2)
    val moved = batch.updated(setOf(late), listOf(row("B", late)))
    check(moved.byUser == mapOf(first to "A", late to "B") && moved.rows.size == 2)
    val leftSite = moved.updated(setOf(late), emptyList())
    check(leftSite.byUser == mapOf(first to "A") && late in leftSite.observed)
    check(leftSite.rows.single().matchedUsers.single().id == first.toString())
    check(runCatching { batch.updated(setOf(late), listOf(row("A", late), row("B", late))) }.isFailure)
    check(batch.byUser[late] == "A")
    val squads = players.take(6).associateWith { "split" } + (players[6] to "alone")
    val people = SquadDirectory(byUser = squads.mapKeys { it.key.uuid }, observed = players.map { it.uuid }.toSet())
    val match = UUID.randomUUID()
    for (preset in listOf("a", "b", "c")) {
        var draft = Draft.from(testPresets.getValue(preset), testCatalog)
        val sides = draft.roster.sides.map { it.id }
        for (i in 0..3) draft = draft.assign(players[i], sides[i % 2])
        draft = draft.assign(players[4], "spectators").assign(players[6], sides.last()).assign(players[7], sides.first())
        val grouped = Matchmaker.groupSides(draft.roster, squads)
        check(grouped.sides.none { "split" in it.squads })
        if (preset == "c") grouped.validateCtf() else TriggerSides.validate(grouped)
        val view = MatchView(ServerPhase.IN_GAME, draft.copy(roster = grouped), matchId = match, synced = true)
        val split = checkNotNull(view.voiceSquads(people))
        check(split.matchId == match && split.members.keys == (players.take(4) + players[6]).map { it.uuid }.toSet())
        check(players.take(4).all { split.members[it.uuid] == "split" } && split.members[players[6].uuid] == "alone")
        val wire = Json.encodeToString(split)
        check(Json.decodeFromString<VoiceSquads>(wire) == split)
        check(view.copy(synced = false).voiceSquads(people) == null)
        check(view.voiceSquads(SquadDirectory()) == null)
        check(view.copy(phase = ServerPhase.FINISHING).voiceSquads(people) == null)
        val changed = draft.assign(players[1], sides[0]).assign(players[5], sides[1]).assign(players[0], null)
        val next = checkNotNull(view.copy(draft = changed).voiceSquads(people))
        check(players[0].uuid !in next.members && next.members[players[1].uuid] == "split")
        check(next.members[players[5].uuid] == "split")
        val left = people.copy(byUser = people.byUser - players[1].uuid)
        check(players[1].uuid !in checkNotNull(view.voiceSquads(left)).members)
        val empty = checkNotNull(view.voiceSquads(people.copy(byUser = emptyMap())))
        check(empty.members.isEmpty())
        val events = mutableListOf<VoiceSquads>()
        var fail = false
        val publisher = VoiceSquadPublisher { if (fail) error("test Redis offline") else events.add(it) }
        publisher.update(split, 0, 1000)
        publisher.update(split.copy(), 200, 1000)
        publisher.update(split, 1000, 1000)
        publisher.update(view.voiceSquads(SquadDirectory()), 1001, 1000)
        check(events.size == 2)
        fail = true
        check(runCatching { publisher.update(next, 1010, 1000) }.isFailure)
        fail = false
        publisher.update(next, 1020, 1000)
        publisher.update(empty, 1030, 1000)
        val restart = empty.copy(matchId = UUID.randomUUID())
        publisher.update(restart, 1040, 1000)
        check(events == listOf(split, split, next, empty, restart))
    }
    println("PASS voice directory: split, solo, spectators, late join, transfer, removals, Redis retries, Trigger and CTF")
}
