package ru.lavafrai.svogame.velocity.matchmaking

import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.velocity.backend.SquadByUsersResponse
import java.util.UUID
import kotlin.random.Random

/** Manual slots take priority. Matchmaking groups the remaining players, scoring always uses sides. */
object Matchmaker {
    fun membership(online: Collection<PlayerId>, response: List<SquadByUsersResponse>): Map<PlayerId, String> {
        val byId = online.associateBy { it.uuid }
        val assignments = mutableMapOf<PlayerId, String>()
        for ((squad, users) in response) {
            require(squad.id.isNotBlank()) { "Пустой ID сквада" }
            for (user in users) {
                val player = byId[UUID.fromString(user.id)] ?: continue
                val old = assignments.put(player, squad.id)
                require(old == null || old == squad.id) { "Игрок ${user.username} числится в двух сквадах" }
            }
        }
        return assignments
    }

    fun distributeSides(
        sides: List<MatchSide>, lobby: List<PlayerId>, observers: Collection<PlayerId>,
        membership: Map<PlayerId, String>, random: Random, fixed: Map<PlayerId, String>,
        previous: Map<String, String>? = null,
    ): MatchRoster {
        val active = lobby.distinct()
        val spectators = active.filter { fixed[it]?.let { side -> side == TriggerSides.OBSERVER } ?: (it in observers) }
        val players = active - spectators.toSet()
        val squads = players.filter { it in membership }.groupBy { membership.getValue(it) }
        val slots = sides.associate { it.id to mutableListOf<PlayerId>() }
        fun smallest() = slots.values.minBy { it.size }

        // Match the legacy order: existing slots, attached squads, free squads, then solo players.
        for (player in players) {
            val side = fixed[player] ?: continue
            requireNotNull(slots[side]) { "Сторона $side недоступна в этом драфте" }.add(player)
        }
        val solos = players.filter { it !in membership && it !in fixed }.toMutableList()
        val free = mutableListOf<List<PlayerId>>()
        for (members in squads.values) {
            val locked = members.mapNotNull(fixed::get).distinct()
            val remaining = members.filterNot { it in fixed }
            when {
                locked.size > 1 -> solos.addAll(remaining) // split by the admin, no preferred side
                locked.size == 1 -> slots.getValue(locked.single()).addAll(remaining)
                members.size > 1 -> free.add(members)
                else -> solos.addAll(members)
            }
        }
        if (previous != null) {
            TeamRotation.assign(slots.values.toList(), free, solos, previous, random)
        } else {
            free.shuffled(random).sortedByDescending { it.size }.forEach { smallest().addAll(it) }
            solos.shuffled(random).forEach { smallest().add(it) }
        }
        val roster = MatchRoster(sides.map { it.copy(players = slots.getValue(it.id).toList()) }, spectators)
        check(roster.participants().toSet() == active.toSet())
        return groupSides(roster, membership)
    }

    /** Keep split squads in the lobby's directory, never publish one squad on multiple sides. */
    fun broken(roster: MatchRoster, membership: Map<PlayerId, String>): Set<String> =
        roster.sides.flatMap { it.players.mapNotNull(membership::get).distinct() }
            .groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    fun groupSides(roster: MatchRoster, membership: Map<PlayerId, String>): MatchRoster {
        val split = broken(roster, membership)
        return roster.copy(sides = roster.sides.map { side ->
            val groups = side.players.filter { it in membership && membership[it] !in split }
                .groupBy { membership.getValue(it) }
            side.copy(squads = groups)
        })
    }

    /** Auto prefers a squad on an eligible side. Only an explicit admin assignment can bypass balance. */
    fun request(
        roster: MatchRoster, matchId: UUID?, id: PlayerId, name: String, preferred: String,
        transfer: Boolean, squadId: String?,
        balance: JoinBalance = JoinBalance.from(roster), publicJoin: Boolean = false,
    ): AddPlayerRequest {
        val present = id in roster.participants()
        require(present == transfer) {
            if (present) "Игрок уже в составе." else "Сначала добавьте игрока через add."
        }
        val squadSide = roster.sides.firstOrNull { squadId in it.squads }?.id
        val target = if (preferred == "auto" || publicJoin) balance.choose(squadSide, preferred) else preferred
        require(target == TriggerSides.OBSERVER || roster.sides.any { it.id == target }) { "Сторона $target не участвует" }
        val squad = squadId.takeUnless {
            target == TriggerSides.OBSERVER || transfer || (squadSide != null && target != squadSide)
        }
        val legacy = when (target) {
            "attack" -> SvoTeam.Attack
            "defense" -> SvoTeam.Defense
            else -> SvoTeam.Spectators
        }
        return AddPlayerRequest(id, name, legacy, target, matchId?.toString(), transfer, squad)
    }
}
