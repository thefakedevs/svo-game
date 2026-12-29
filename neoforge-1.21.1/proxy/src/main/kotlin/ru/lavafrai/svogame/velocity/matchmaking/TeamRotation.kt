package ru.lavafrai.svogame.velocity.matchmaking

import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.match.MatchRoster
import kotlin.random.Random

/** Only fighters count. The previous mode, team names and number of sides can all change. */
internal fun MatchRoster.fighterTeams(): Map<String, String> = buildMap {
    for (side in sides) for (id in side.players) put(id.uuid.toString(), side.id)
}

/** Fixed players and squads attached to them are already in slots and never move. */
internal object TeamRotation {
    private class Group(val players: List<PlayerId>, val origins: IntArray, var side: Int = -1)

    fun assign(
        slots: List<MutableList<PlayerId>>, squads: List<List<PlayerId>>, solos: List<PlayerId>,
        previous: Map<String, String>, random: Random,
    ) {
        val origins = previous.values.distinct()
        fun counts(players: List<PlayerId>): IntArray {
            val result = IntArray(origins.size)
            for (p in players) {
                val old = previous[p.uuid.toString()] ?: continue
                result[origins.indexOf(old)]++
            }
            return result
        }
        val groups = (squads.shuffled(random).sortedByDescending { it.size } +
            solos.shuffled(random).map(::listOf)).map { Group(it, counts(it)) }
        val sizes = slots.map { it.size }.toIntArray()
        val totals = slots.map(::counts)
        val order = slots.indices.shuffled(random)
        val placement = pack(sizes, groups.take(squads.size), solos.size, order)
        for ((i, group) in groups.withIndex()) {
            val side = placement.getOrNull(i) ?: order.minWith(compareBy({ sizes[it] }, { side ->
                origins.indices.sumOf { group.origins[it] * totals[side][it] }
            }))
            group.side = side
            sizes[side] += group.players.size
            for (k in origins.indices) totals[side][k] += group.origins[k]
        }

        // For each old side, n teammates together contribute n*(n-1)/2 repeated pairs.
        // Accept only strict improvements that keep the optimal side sizes (possibly permuted).
        fun exchange(a: Group, b: Group): Boolean {
            val left = a.side
            val right = b.side
            if (left == right) return false
            val delta = b.players.size - a.players.size
            if (delta != 0 && delta != sizes[right] - sizes[left]) return false
            var cost = 0
            for (k in origins.indices) {
                val d = b.origins[k] - a.origins[k]
                cost += d * (totals[left][k] - totals[right][k] + d)
            }
            if (cost >= 0) return false
            for (k in origins.indices) {
                val d = b.origins[k] - a.origins[k]
                totals[left][k] += d
                totals[right][k] -= d
            }
            sizes[left] += delta
            sizes[right] -= delta
            a.side = right
            b.side = left
            return true
        }
        if (origins.isNotEmpty()) {
            val empty = Group(emptyList(), IntArray(origins.size))
            do {
                var improved = false
                for ((i, group) in groups.withIndex()) {
                    for (side in order) {
                        empty.side = side
                        if (exchange(group, empty)) improved = true
                    }
                    for (j in 0 until i) if (exchange(group, groups[j])) improved = true
                }
            } while (improved)
        }
        for (group in groups) slots[group.side].addAll(group.players)
    }

    /** Largest first usually suffices. If it leaves a gap, retain one packing per reachable
     * size tuple for the indivisible squads. Solos always fill the smallest sides afterwards. */
    private fun pack(initial: IntArray, squads: List<Group>, solos: Int, order: List<Int>): List<Int> {
        fun gap(sizes: IntArray): Int {
            val final = sizes.copyOf()
            repeat(solos) { final[order.minBy { final[it] }]++ }
            return final.max() - final.min()
        }
        val sizes = initial.copyOf()
        val greedy = squads.map { group ->
            val side = order.minBy { sizes[it] }
            sizes[side] += group.players.size
            side
        }
        if (squads.size < 2 || gap(sizes) <= 1) return greedy
        data class Plan(val counts: IntArray, val assignment: List<Int>)
        var plans = listOf(Plan(initial, emptyList()))
        for (group in squads) {
            val next = mutableMapOf<List<Int>, Plan>()
            for (plan in plans) for (side in order) {
                val counts = plan.counts.copyOf()
                counts[side] += group.players.size
                next.getOrPut(counts.sorted()) { Plan(counts, plan.assignment + side) }
            }
            plans = next.values.toList()
        }
        return plans.minBy { gap(it.counts) }.assignment
    }
}
