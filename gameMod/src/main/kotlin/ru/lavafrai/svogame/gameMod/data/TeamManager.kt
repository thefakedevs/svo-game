package ru.lavafrai.svogame.gameMod.data

import net.minecraft.server.MinecraftServer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.scores.Team
import ru.lavafrai.svogame.shared.models.SvoTeam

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
        for (team in scoreboard.playerTeams) {
            if (team.name.startsWith("svo_")) {
                team.players.forEach { playerName ->
                    scoreboard.removePlayerFromTeam(playerName, team)
                }
            }
        }
    }

    fun addPlayerToTeam(player: Player, team: SvoTeam) {
        val scoreboard = server.overworld().scoreboard
        val teamName = when (team) {
            SvoTeam.Attack -> ATTACK_TEAM_NAME
            SvoTeam.Defense -> DEFENCE_TEAM_NAME
            SvoTeam.Spectators -> SPECTATOR_TEAM_NAME
        }
        val mcTeam = scoreboard.getPlayerTeam(teamName) ?: return
        scoreboard.addPlayerToTeam(player.scoreboardName, mcTeam)
    }

    fun getPlayerTeam(player: Player): SvoTeam? {
        val scoreboard = server.overworld().scoreboard
        val team = scoreboard.getPlayersTeam(player.scoreboardName) ?: return null
        return when (team.name) {
            ATTACK_TEAM_NAME -> SvoTeam.Attack
            DEFENCE_TEAM_NAME -> SvoTeam.Defense
            else -> null
        }
    }

    companion object {
        const val ATTACK_TEAM_NAME = "svo_attack"
        const val DEFENCE_TEAM_NAME = "svo_defence"
        const val SPECTATOR_TEAM_NAME = "svo_spectator"
    }
}