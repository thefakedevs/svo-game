package ru.lavafrai.svogame.velocity

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.match.MatchRoster
import ru.lavafrai.svogame.shared.models.match.TriggerSides
import ru.lavafrai.svogame.shared.models.match.sideOf

/** Read a single roster snapshot for each TAB entry. Never borrow a stale CTF side in Trigger. */
internal data class TeamLabel(val name: String, val color: NamedTextColor) {
    fun nickname(username: String): Component = Component.text(username, color)

    companion object {
        fun resolve(id: PlayerId, roster: MatchRoster?): TeamLabel {
            val side = roster?.sideOrObserver(id) ?: return TeamLabel("", NamedTextColor.WHITE)
            val name = roster.sides.firstOrNull { it.id == side }?.displayName ?: "Наблюдатели"
            return TeamLabel(name, color(side))
        }

        fun color(side: String) = when (side) {
            "blue", "defense" -> NamedTextColor.BLUE
            "red", "attack" -> NamedTextColor.RED
            "green" -> NamedTextColor.GREEN
            TriggerSides.OBSERVER -> NamedTextColor.GRAY
            else -> NamedTextColor.WHITE
        }
    }
}

internal fun MatchRoster.sideOrObserver(id: PlayerId): String? =
    sideOf(id.uuid) ?: TriggerSides.OBSERVER.takeIf { id in spectators }
