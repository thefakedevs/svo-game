package ru.lavafrai.svogame.gameMod.shared.data

import net.minecraft.server.MinecraftServer
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Player
import net.minecraft.world.scores.Team
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.match.MatchRoster

class TeamManager(val server: MinecraftServer) {
    fun prepareTeams() {
        val scoreboard = server.overworld().scoreboard
        val teamsCreated = scoreboard.playerTeams
        if (!teamsCreated.any { team -> team.name == ATTACK_TEAM_NAME }) {
            val attackTeam = scoreboard.addPlayerTeam(ATTACK_TEAM_NAME)
            attackTeam.color = net.minecraft.ChatFormatting.RED
            attackTeam.displayName = net.minecraft.network.chat.Component.translatable("svocraft.team.attack")
            attackTeam.nameTagVisibility = Team.Visibility.HIDE_FOR_OTHER_TEAMS
        }
        if (!teamsCreated.any { team -> team.name == DEFENCE_TEAM_NAME }) {
            val defenceTeam = scoreboard.addPlayerTeam(DEFENCE_TEAM_NAME)
            defenceTeam.color = net.minecraft.ChatFormatting.BLUE
            defenceTeam.displayName = net.minecraft.network.chat.Component.translatable("svocraft.team.defence")
            defenceTeam.nameTagVisibility = Team.Visibility.HIDE_FOR_OTHER_TEAMS
        }
        if (!teamsCreated.any { team -> team.name == SPECTATOR_TEAM_NAME }) {
            val spectatorTeam = scoreboard.addPlayerTeam(SPECTATOR_TEAM_NAME)
            spectatorTeam.color = net.minecraft.ChatFormatting.GRAY
            spectatorTeam.displayName = net.minecraft.network.chat.Component.translatable("svocraft.team.spectator")
            spectatorTeam.nameTagVisibility = Team.Visibility.ALWAYS
        }
        // Clear all offline players from svo teams
        val knownPlayers = server.playerList.players.map { it.scoreboardName }.toSet()
        val svoTeams = listOf(ATTACK_TEAM_NAME, DEFENCE_TEAM_NAME, SPECTATOR_TEAM_NAME)
        for (teamName in svoTeams) {
            val team = scoreboard.getPlayerTeam(teamName) ?: continue
            val members = team.players.toList()
            for (member in members) {
                if (member !in knownPlayers) {
                    scoreboard.removePlayerFromTeam(member, team)
                }
            }
        }

    }

    fun prepareExtractionSquads(roster: MatchRoster) {
        val scoreboard = server.overworld().scoreboard
        roster.sides.forEachIndexed { index, side ->
            val teamName = extractionTeamName(side.id)
            val team = scoreboard.getPlayerTeam(teamName) ?: scoreboard.addPlayerTeam(teamName)
            team.color = EXTRACTION_COLORS[index % EXTRACTION_COLORS.size]
            team.displayName = Component.literal(side.displayName)
            team.nameTagVisibility = Team.Visibility.HIDE_FOR_OTHER_TEAMS
            side.players.forEach { playerId ->
                val player = server.playerList.getPlayer(playerId.uuid) ?: return@forEach
                scoreboard.addPlayerToTeam(player.scoreboardName, team)
            }
        }
        roster.spectators.forEach { playerId ->
            val player = server.playerList.getPlayer(playerId.uuid) ?: return@forEach
            addPlayerToTeam(player, SvoTeam.Spectators)
        }
    }

    fun addPlayerToExtractionSquad(player: Player, roster: MatchRoster): String? {
        val side = roster.sides.firstOrNull { side ->
            side.players.any { it.uuid == player.uuid }
        } ?: return null
        val scoreboard = server.overworld().scoreboard
        val team = scoreboard.getPlayerTeam(extractionTeamName(side.id)) ?: return null
        scoreboard.addPlayerToTeam(player.scoreboardName, team)
        return side.squadId ?: side.id
    }

    fun addPlayerToTeam(player: Player, team: SvoTeam) {
        addPlayerToTeamByName(player.scoreboardName, team)
    }

    fun addPlayerToTeamByName(playerName: String, team: SvoTeam) {
        val scoreboard = server.overworld().scoreboard
        val teamName = when (team) {
            SvoTeam.Attack -> ATTACK_TEAM_NAME
            SvoTeam.Defense -> DEFENCE_TEAM_NAME
            SvoTeam.Spectators -> SPECTATOR_TEAM_NAME
        }
        val mcTeam = scoreboard.getPlayerTeam(teamName) ?: return
        scoreboard.addPlayerToTeam(playerName, mcTeam)
    }

    fun clearAllSvoTeams() {
        val scoreboard = server.overworld().scoreboard
        listOf(ATTACK_TEAM_NAME, DEFENCE_TEAM_NAME, SPECTATOR_TEAM_NAME).forEach { teamName ->
            val team = scoreboard.getPlayerTeam(teamName) ?: return@forEach
            team.players.toList().forEach { player ->
                scoreboard.removePlayerFromTeam(player, team)
            }
        }
        scoreboard.playerTeams
            .filter { it.name.startsWith(EXTRACTION_TEAM_PREFIX) }
            .forEach { team ->
                team.players.toList().forEach { player ->
                    scoreboard.removePlayerFromTeam(player, team)
                }
            }
    }

    fun getPlayerTeam(player: Player): SvoTeam? {
        val scoreboard = server.overworld().scoreboard
        val team = scoreboard.getPlayersTeam(player.scoreboardName) ?: return null
        return when (team.name) {
            ATTACK_TEAM_NAME -> SvoTeam.Attack
            DEFENCE_TEAM_NAME -> SvoTeam.Defense
            SPECTATOR_TEAM_NAME -> SvoTeam.Spectators
            else -> null
        }
    }

    companion object {
        const val ATTACK_TEAM_NAME = "svo_attack"
        const val DEFENCE_TEAM_NAME = "svo_defence"
        const val SPECTATOR_TEAM_NAME = "svo_spectator"
        private const val EXTRACTION_TEAM_PREFIX = "svoex_"
        private val EXTRACTION_COLORS = listOf(
            ChatFormatting.GREEN,
            ChatFormatting.AQUA,
            ChatFormatting.YELLOW,
            ChatFormatting.LIGHT_PURPLE,
            ChatFormatting.GOLD,
            ChatFormatting.WHITE,
        )

        fun extractionTeamName(sideId: String): String {
            val normalized = sideId.lowercase().replace(Regex("[^a-z0-9_]"), "_")
            return "$EXTRACTION_TEAM_PREFIX$normalized"
        }
    }
}
