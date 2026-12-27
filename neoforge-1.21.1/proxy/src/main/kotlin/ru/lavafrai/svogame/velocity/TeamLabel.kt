package ru.lavafrai.svogame.velocity

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.match.MatchRoster
import ru.lavafrai.svogame.shared.models.match.TriggerSides
import ru.lavafrai.svogame.shared.models.match.sideOf

/** Read a single roster snapshot for each TAB entry. Never borrow a stale CTF side in Trigger. */
internal data class TeamLabel(val name: String, val color: NamedTextColor) {
    fun nickname(username: String): Component = Component.text(username, color)

    companion object {
        private val unassigned = TeamLabel("", NamedTextColor.WHITE)
        private val attack = TeamLabel("Attack", NamedTextColor.RED)
        private val defense = TeamLabel("Defense", NamedTextColor.BLUE)
        private val observers = TeamLabel("Spectators", NamedTextColor.GRAY)

        fun resolve(id: PlayerId, roster: MatchRoster?, classic: TeamManager): TeamLabel {
            if (roster != null) {
                val side = roster.sideOrObserver(id) ?: return unassigned
                return TeamLabel(TriggerLobby.display(side), TriggerLobby.color(side))
            }
            return when (classic.getPlayerTeam(id)) {
                SvoTeam.Attack -> attack
                SvoTeam.Defense -> defense
                SvoTeam.Spectators -> observers
                null -> unassigned
            }
        }
    }
}

internal fun MatchRoster.sideOrObserver(id: PlayerId): String? =
    sideOf(id.uuid) ?: TriggerSides.OBSERVER.takeIf { id in spectators }
