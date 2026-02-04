package ru.lavafrai.svogame.velocity

import com.velocitypowered.api.proxy.Player
import io.github.miniplaceholders.api.Expansion;
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.Context
import net.kyori.adventure.text.minimessage.tag.Tag
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.toPlayerId

class SvoPlaceholderExpansion(
    private val teamManager: TeamManager
) {
    fun register() {
        val expansion = Expansion.builder("svo")
            .audiencePlaceholder("team_color") { audience: Audience, _: ArgumentQueue, _: Context ->
                val player = audience as? Player
                    ?: return@audiencePlaceholder Tag.preProcessParsed("")

                val team = teamManager.getPlayerTeam(player.uniqueId.toPlayerId())
                val colorCode = getTeamColorCode(team)
                Tag.preProcessParsed(colorCode)
            }
            .audiencePlaceholder("team_name") { audience: Audience, _: ArgumentQueue, _: Context ->
                val player = audience as? Player
                    ?: return@audiencePlaceholder Tag.selfClosingInserting(Component.empty())

                val team = teamManager.getPlayerTeam(player.uniqueId.toPlayerId())
                val name = getTeamName(team)
                Tag.selfClosingInserting(Component.text(name))
            }
            .build()

        expansion.register()
    }

    private fun getTeamColorCode(team: SvoTeam?): String {
        return when (team) {
            SvoTeam.Attack -> "<red>"
            SvoTeam.Defense -> "<blue>"
            SvoTeam.Spectators -> "<gray>"
            null -> "<white>"
        }
    }

    private fun getTeamName(team: SvoTeam?): String {
        return when (team) {
            SvoTeam.Attack -> "Attack"
            SvoTeam.Defense -> "Defense"
            SvoTeam.Spectators -> "Spectators"
            null -> ""
        }
    }
}
