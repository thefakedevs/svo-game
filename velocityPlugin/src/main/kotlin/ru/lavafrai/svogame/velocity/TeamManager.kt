package ru.lavafrai.svogame.velocity

import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import net.kyori.adventure.text.format.NamedTextColor
import net.william278.velocitab.api.VelocitabAPI
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.toPlayerId

class TeamManager(private val server: ProxyServer? = null) {
    var attackTeam = mutableListOf<PlayerId>()
    var defenseTeam = mutableListOf<PlayerId>()
    var spectatorsTeam = mutableListOf<PlayerId>()
    val teams = listOf(attackTeam, defenseTeam, spectatorsTeam)

    private fun getListByTeam(team: SvoTeam): MutableList<PlayerId> {
        return when (team) {
            SvoTeam.Attack -> attackTeam
            SvoTeam.Defense -> defenseTeam
            SvoTeam.Spectators -> spectatorsTeam
        }
    }

    /**
     * Adds a player to the specified team, removing them from any other team they may be on.
     * @param player The player to add to the team.
     * @param team The team to add the player to.
     * @return True if the player was moved from another team, false if they were not on any other
     * team.
     */
    fun addToTeam(player: PlayerId, team: SvoTeam): Boolean {
        var moved = false
        val targetTeam = getListByTeam(team)

        teams.forEach { teamList ->
            if (teamList.any { it.uuid == player.uuid }) {
                teamList.removeIf { it.uuid == player.uuid }
                if (teamList !== targetTeam) {
                    moved = true
                }
            }
        }

        targetTeam.add(player)
        
        server?.getPlayer(player.uuid)?.orElse(null)?.let { velocityPlayer ->
            updatePlayerTabColor(velocityPlayer)
        }
        
        return moved
    }

    fun addToAttack(player: PlayerId) = addToTeam(player, SvoTeam.Attack)
    fun addToDefense(player: PlayerId) = addToTeam(player, SvoTeam.Defense)
    fun addToSpectators(player: PlayerId) = addToTeam(player, SvoTeam.Spectators)
    fun removeFromTeams(player: PlayerId) {
        teams.forEach { teamList -> teamList.removeIf { it.uuid == player.uuid } }
        
        server?.getPlayer(player.uuid)?.orElse(null)?.let { velocityPlayer ->
            updatePlayerTabColor(velocityPlayer)
        }
    }

    fun getPlayerTeam(player: PlayerId): SvoTeam? {
        return when {
            attackTeam.any { it.uuid == player.uuid } -> SvoTeam.Attack
            defenseTeam.any { it.uuid == player.uuid } -> SvoTeam.Defense
            spectatorsTeam.any { it.uuid == player.uuid } -> SvoTeam.Spectators
            else -> null
        }
    }

    fun getTeamIds() = listOf("attack", "defense", "spectators")
    fun getTeamById(id: String) =
            when (id.lowercase()) {
                "attack" -> SvoTeam.Attack
                "defense" -> SvoTeam.Defense
                "spectators" -> SvoTeam.Spectators
                else -> error("Unknown team $id")
            }

    fun getIdByTeam(team: SvoTeam) =
            when (team) {
                SvoTeam.Attack -> "attack"
                SvoTeam.Defense -> "defense"
                SvoTeam.Spectators -> "spectators"
            }

    fun swapAttackAndDefense() {
        val temp = attackTeam.toList()
        attackTeam.clear()
        attackTeam.addAll(defenseTeam)
        defenseTeam.clear()
        defenseTeam.addAll(temp)
        
        // Update TAB colors for all swapped players
        server?.let { srv ->
            (attackTeam + defenseTeam).forEach { playerId ->
                srv.getPlayer(playerId.uuid)?.orElse(null)?.let { velocityPlayer ->
                    updatePlayerTabColor(velocityPlayer)
                }
            }
        }
    }

    fun updatePlayerTabColor(player: Player) {
        try{
            Class.forName("net.william278.velocitab.api.VelocitabAPI")
        } catch (e: ClassNotFoundException) {
            return
        }
        val velocitabAPI = VelocitabAPI.getInstance()
        val team = getPlayerTeam(player.uniqueId.toPlayerId())
        
        val color = when (team) {
            SvoTeam.Attack -> NamedTextColor.RED
            SvoTeam.Defense -> NamedTextColor.BLUE
            SvoTeam.Spectators -> NamedTextColor.GRAY
            null -> NamedTextColor.WHITE
        }
        
        val colorCode = when (color) {
            NamedTextColor.RED -> "<red>"
            NamedTextColor.BLUE -> "<blue>"
            NamedTextColor.GRAY -> "<gray>"
            else -> "<white>"
        }
        
        velocitabAPI.setCustomPlayerName(player, colorCode + player.username)
    }

    fun playersNotInTeams(): List<PlayerId> {
        val allPlayers = server?.allPlayers?.map { it.uniqueId.toPlayerId() } ?: return emptyList()
        return allPlayers.filter { playerId ->
            teams.none { teamList -> teamList.any { it.uuid == playerId.uuid } }
        }
    }
}
