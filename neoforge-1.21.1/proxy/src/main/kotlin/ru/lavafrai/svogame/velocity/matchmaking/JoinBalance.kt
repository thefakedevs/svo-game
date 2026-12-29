package ru.lavafrai.svogame.velocity.matchmaking

import ru.lavafrai.svogame.shared.models.match.MatchRoster
import kotlin.random.Random

/** The roster owns the slot until the match ends. A long absence affects new arrivals only. */
data class JoinBalance(val sizes: Map<String, Int>) {
    val allowed = sizes.filterValues { it == sizes.values.minOrNull() }.keys.toList()

    fun choose(squadTeam: String?, preferred: String? = null, random: Random = Random.Default): String {
        require(allowed.isNotEmpty()) { "Нет доступных команд" }
        if (preferred != null && preferred != "auto") {
            require(preferred in allowed) { "Для входа доступны команды ${allowed.joinToString()}" }
            return preferred
        }
        return squadTeam?.takeIf { it in allowed } ?: allowed.random(random)
    }

    companion object {
        fun from(roster: MatchRoster, offlineSince: Map<String, Long> = emptyMap(),
                 now: Long = 0, graceSeconds: Int = 0) = JoinBalance(roster.sides.associate { side ->
            side.id to side.players.count { player ->
                val left = offlineSince[player.uuid.toString()]
                left == null || now - left < graceSeconds * 1000L
            }
        })
    }
}
