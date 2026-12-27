package ru.lavafrai.svogame.velocity

import com.velocitypowered.api.proxy.ProxyServer
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.toPlayerId
import java.util.concurrent.CopyOnWriteArrayList

class TeamManager(private val server: ProxyServer? = null) {
    val attackTeam = CopyOnWriteArrayList<PlayerId>()
    val defenseTeam = CopyOnWriteArrayList<PlayerId>()
    val spectatorsTeam = CopyOnWriteArrayList<PlayerId>()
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
    @Synchronized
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
        
        return moved
    }

    fun addToAttack(player: PlayerId) = addToTeam(player, SvoTeam.Attack)
    fun addToDefense(player: PlayerId) = addToTeam(player, SvoTeam.Defense)
    fun addToSpectators(player: PlayerId) = addToTeam(player, SvoTeam.Spectators)
    @Synchronized
    fun removeFromTeams(player: PlayerId) {
        teams.forEach { teamList -> teamList.removeIf { it.uuid == player.uuid } }
    }

    /** Clears every roster slot (attack, defense, spectators), including offline players. */
    @Synchronized
    fun clearAllTeams() {
        attackTeam.clear()
        defenseTeam.clear()
        spectatorsTeam.clear()
    }

    @Synchronized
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

    @Synchronized
    fun swapAttackAndDefense() {
        val temp = attackTeam.toList()
        attackTeam.clear()
        attackTeam.addAll(defenseTeam)
        defenseTeam.clear()
        defenseTeam.addAll(temp)
    }

    fun playersNotInTeams(): List<PlayerId> {
        val allPlayers = server?.allPlayers?.map { it.uniqueId.toPlayerId() } ?: return emptyList()
        return allPlayers.filter { playerId ->
            teams.none { teamList -> teamList.any { it.uuid == playerId.uuid } }
        }
    }
}
