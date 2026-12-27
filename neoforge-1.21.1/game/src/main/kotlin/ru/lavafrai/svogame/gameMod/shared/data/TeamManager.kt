package ru.lavafrai.svogame.gameMod.shared.data

import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.scores.PlayerTeam
import net.minecraft.world.scores.Team
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.match.MatchRoster

class TeamManager(val server: MinecraftServer) {
    fun prepareTeams() {
        val scoreboard = server.overworld().scoreboard
        val teamsCreated = scoreboard.playerTeams
        if (!teamsCreated.any { team -> team.name == ATTACK_TEAM_NAME }) {
            val attackTeam = scoreboard.addPlayerTeam(ATTACK_TEAM_NAME)
            attackTeam.color = ChatFormatting.RED
            attackTeam.displayName = Component.translatable("svocraft.team.attack")
            attackTeam.nameTagVisibility = Team.Visibility.HIDE_FOR_OTHER_TEAMS
        }
        if (!teamsCreated.any { team -> team.name == DEFENCE_TEAM_NAME }) {
            val defenceTeam = scoreboard.addPlayerTeam(DEFENCE_TEAM_NAME)
            defenceTeam.color = ChatFormatting.BLUE
            defenceTeam.displayName = Component.translatable("svocraft.team.defence")
            defenceTeam.nameTagVisibility = Team.Visibility.HIDE_FOR_OTHER_TEAMS
        }
        if (!teamsCreated.any { team -> team.name == SPECTATOR_TEAM_NAME }) {
            val spectatorTeam = scoreboard.addPlayerTeam(SPECTATOR_TEAM_NAME)
            spectatorTeam.color = ChatFormatting.GRAY
            spectatorTeam.displayName = Component.translatable("svocraft.team.spectator")
            spectatorTeam.nameTagVisibility = Team.Visibility.ALWAYS
        }
        ensureExtractionObserverTeam()

        val knownPlayers = server.playerList.players.map { it.scoreboardName }.toSet()
        val svoTeams = listOf(ATTACK_TEAM_NAME, DEFENCE_TEAM_NAME, SPECTATOR_TEAM_NAME, EXTRACTION_OBSERVERS_TEAM_NAME)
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
        ensureExtractionObserverTeam()
        val colors = visuallyDistantColors(roster.sides.size)
        roster.sides.forEachIndexed { index, side ->
            val teamName = extractionTeamName(side.id)
            val team = scoreboard.getPlayerTeam(teamName) ?: scoreboard.addPlayerTeam(teamName)
            team.color = colors[index]
            team.displayName = Component.literal(side.displayName)
            team.nameTagVisibility = Team.Visibility.HIDE_FOR_OTHER_TEAMS
            side.players.forEach { playerId ->
                val player = server.playerList.getPlayer(playerId.uuid) ?: return@forEach
                scoreboard.addPlayerToTeam(player.scoreboardName, team)
            }
        }
        roster.spectators.forEach { playerId ->
            val player = server.playerList.getPlayer(playerId.uuid) ?: return@forEach
            addPlayerToExtractionObservers(player)
        }
    }

    fun prepareExtractionPlayer(player: Player, roster: MatchRoster): String? {
        val squadId = addPlayerToExtractionSquad(player, roster)
        if (squadId != null) return squadId
        if (roster.spectators.any { it.uuid == player.uuid }) {
            addPlayerToExtractionObservers(player)
        }
        return null
    }

    fun addPlayerToExtractionSquad(player: Player, roster: MatchRoster): String? {
        getExtractionSquadId(player)?.let { return it }
        if (isExtractionObserver(player)) return null
        val side = roster.sides.firstOrNull { side ->
            side.players.any { it.uuid == player.uuid }
        } ?: return null
        val scoreboard = server.overworld().scoreboard
        val team = scoreboard.getPlayerTeam(extractionTeamName(side.id)) ?: return null
        scoreboard.addPlayerToTeam(player.scoreboardName, team)
        return side.id
    }

    fun addPlayerToExtractionObservers(player: Player) {
        val scoreboard = server.overworld().scoreboard
        val team = ensureExtractionObserverTeam()
        scoreboard.addPlayerToTeam(player.scoreboardName, team)
    }

    fun getExtractionSquadId(player: Player): String? {
        val teamName = server.overworld().scoreboard.getPlayersTeam(player.scoreboardName)?.name ?: return null
        return extractionSquadIdFromTeamName(teamName)
    }

    fun isExtractionObserver(player: Player): Boolean {
        return server.overworld().scoreboard.getPlayersTeam(player.scoreboardName)?.name == EXTRACTION_OBSERVERS_TEAM_NAME
    }

    fun extractionSquadIds(): Set<String> {
        return server.overworld().scoreboard.playerTeams
            .mapNotNull { team -> extractionSquadIdFromTeamName(team.name) }
            .toSet()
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
        listOf(ATTACK_TEAM_NAME, DEFENCE_TEAM_NAME, SPECTATOR_TEAM_NAME, EXTRACTION_OBSERVERS_TEAM_NAME).forEach { teamName ->
            val team = scoreboard.getPlayerTeam(teamName) ?: return@forEach
            team.players.toList().forEach { player ->
                scoreboard.removePlayerFromTeam(player, team)
            }
        }
        scoreboard.playerTeams
            .filter { it.name.startsWith(EXTRACTION_TEAM_PREFIX) || it.name.startsWith(TRIGGER_TEAM_PREFIX) }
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

    private fun ensureExtractionObserverTeam(): PlayerTeam {
        val scoreboard = server.overworld().scoreboard
        val existing = scoreboard.getPlayerTeam(EXTRACTION_OBSERVERS_TEAM_NAME)
        if (existing != null) return existing
        return scoreboard.addPlayerTeam(EXTRACTION_OBSERVERS_TEAM_NAME).also { team ->
            team.color = ChatFormatting.GRAY
            team.displayName = Component.literal("SVOEX Observers")
            team.nameTagVisibility = Team.Visibility.ALWAYS
        }
    }

    companion object {
        const val ATTACK_TEAM_NAME = "svo_attack"
        const val DEFENCE_TEAM_NAME = "svo_defence"
        const val SPECTATOR_TEAM_NAME = "svo_spectator"
        const val TRIGGER_TEAM_PREFIX = "svo_tr_"
        const val EXTRACTION_TEAM_PREFIX = "svoex_"
        const val EXTRACTION_OBSERVERS_TEAM_ID = "observers"
        const val EXTRACTION_OBSERVERS_TEAM_NAME = "svoex_observers"
        private val EXTRACTION_COLOR_CANDIDATES = listOf(
            ColorCandidate(ChatFormatting.RED, 0xFF5555),
            ColorCandidate(ChatFormatting.AQUA, 0x55FFFF),
            ColorCandidate(ChatFormatting.YELLOW, 0xFFFF55),
            ColorCandidate(ChatFormatting.LIGHT_PURPLE, 0xFF55FF),
            ColorCandidate(ChatFormatting.GREEN, 0x55FF55),
            ColorCandidate(ChatFormatting.BLUE, 0x5555FF),
            ColorCandidate(ChatFormatting.GOLD, 0xFFAA00),
            ColorCandidate(ChatFormatting.DARK_AQUA, 0x00AAAA),
            ColorCandidate(ChatFormatting.DARK_PURPLE, 0xAA00AA),
            ColorCandidate(ChatFormatting.DARK_GREEN, 0x00AA00),
            ColorCandidate(ChatFormatting.DARK_RED, 0xAA0000),
            ColorCandidate(ChatFormatting.DARK_BLUE, 0x0000AA),
            ColorCandidate(ChatFormatting.WHITE, 0xFFFFFF),
        )

        private data class ColorCandidate(
            val formatting: ChatFormatting,
            val rgb: Int,
        )

        private fun visuallyDistantColors(count: Int): List<ChatFormatting> {
            if (count <= 0) return emptyList()

            val selected = mutableListOf(EXTRACTION_COLOR_CANDIDATES.first())
            while (selected.size < count && selected.size < EXTRACTION_COLOR_CANDIDATES.size) {
                val next = EXTRACTION_COLOR_CANDIDATES
                    .filterNot(selected::contains)
                    .maxWith(
                        compareBy<ColorCandidate> { candidate ->
                            selected.minOf { existing -> colorDistanceSquared(candidate.rgb, existing.rgb) }
                        }.thenBy { it.formatting.name }
                    )
                selected += next
            }

            return List(count) { index ->
                selected[index % selected.size].formatting
            }
        }

        private fun colorDistanceSquared(left: Int, right: Int): Int {
            val dr = ((left shr 16) and 0xFF) - ((right shr 16) and 0xFF)
            val dg = ((left shr 8) and 0xFF) - ((right shr 8) and 0xFF)
            val db = (left and 0xFF) - (right and 0xFF)
            return dr * dr + dg * dg + db * db
        }

        fun extractionTeamName(sideId: String): String {
            val normalized = sideId.lowercase().replace(Regex("[^a-z0-9_]"), "_")
            return "$EXTRACTION_TEAM_PREFIX$normalized"
        }

        fun extractionSquadIdFromTeamName(teamName: String): String? {
            if (teamName == EXTRACTION_OBSERVERS_TEAM_NAME) return null
            if (!teamName.startsWith(EXTRACTION_TEAM_PREFIX)) return null
            return teamName.removePrefix(EXTRACTION_TEAM_PREFIX).ifBlank { null }
        }
    }
}
