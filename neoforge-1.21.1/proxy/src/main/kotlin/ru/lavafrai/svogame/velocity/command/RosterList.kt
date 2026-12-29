package ru.lavafrai.svogame.velocity.command

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor.*
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.match.MatchRoster
import ru.lavafrai.svogame.shared.models.match.participants
import ru.lavafrai.svogame.velocity.TeamLabel
import ru.lavafrai.svogame.velocity.matchmaking.Matchmaker

/** Render the supplied roster, including previews. No backend requests or changes to the draft. */
internal fun AdminMenu.rosterLines(
    roster: MatchRoster,
    pins: Map<String, String>,
    membership: Map<PlayerId, String>,
    squadNames: Map<String, String>,
    showUnassigned: Boolean,
): List<Component> = buildList {
    fun names(players: Collection<PlayerId>) =
        players.map(::name).sortedWith(String.CASE_INSENSITIVE_ORDER).joinToString(", ").ifBlank { "—" }
    fun label(id: String) = squadNames[id]?.takeIf { it.isNotBlank() } ?: id.take(8)

    // The match keeps intact squads. A split squad only exists in the proxy directory.
    val directory = membership.toMutableMap()
    for (side in roster.sides) for ((squad, members) in side.squads) {
        for (player in members) directory[player] = squad
    }
    for (side in roster.sides) {
        val groups = side.players.groupBy { directory[it] }
        val sections = groups.keys.filterNotNull().sortedBy { label(it).lowercase() }.map { id ->
            "[${label(id)}] ${names(groups.getValue(id))}"
        } + listOfNotNull(groups[null]?.let(::names))
        val members = sections.joinToString("   ·   ").ifBlank { "—" }
        add(Component.text("${side.displayName}  [${side.id}]  ${side.players.size}   $members", TeamLabel.color(side.id)))
    }
    add(Component.text("Наблюдатели  ${roster.spectators.size}   ${names(roster.spectators)}", GRAY))
    val assigned = roster.participants().toSet()
    val fixed = assigned.filter { it.uuid.toString() in pins }
    if (fixed.isNotEmpty()) add(Component.text("Закреплены  ${names(fixed)}", GRAY))
    val split = Matchmaker.broken(roster, directory).map(::label).sortedWith(String.CASE_INSENSITIVE_ORDER)
    if (split.isNotEmpty()) add(Component.text("Разбитые сквады  ${split.joinToString()}", YELLOW))
    if (showUnassigned) {
        val free = lobby - assigned
        if (free.isNotEmpty()) add(Component.text("Без команды  ${free.size}   ${names(free)}", GRAY))
    }
}
