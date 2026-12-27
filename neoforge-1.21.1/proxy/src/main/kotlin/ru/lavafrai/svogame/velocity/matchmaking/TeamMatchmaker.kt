package ru.lavafrai.svogame.velocity.matchmaking

import com.velocitypowered.api.proxy.Player
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.backend.SquadBackendClient
import ru.lavafrai.svogame.velocity.backend.SquadByUsersResponse
import ru.lavafrai.svogame.velocity.util.toPlayerId
import java.util.UUID
import kotlin.math.abs
import kotlin.random.Random

class TeamMatchmaker(
    private val squadBackendClient: SquadBackendClient,
) {
    fun run(plugin: SvoVelocityPlugin): MatchmakingResult {
        val cleanup = cleanupOfflineAssignments(plugin)

        val onlinePlayers = plugin.server.allPlayers.sortedBy { it.username.lowercase() }
        val onlineByUuid = onlinePlayers.associateBy { it.uniqueId }
        val spectatorUuids = plugin.teamManager.spectatorsTeam
            .mapNotNull { playerId -> onlineByUuid[playerId.uuid]?.uniqueId }
            .toSet()

        val candidates = onlinePlayers.filter { it.uniqueId !in spectatorUuids }
        val candidateUuids = candidates.map(Player::getUniqueId).toSet()
        if (candidates.isEmpty()) {
            return MatchmakingResult(
                cleanup = cleanup,
                finalAttackSize = 0,
                finalDefenseSize = 0,
                assignedToAttack = emptyList(),
                assignedToDefense = emptyList(),
                brokenSquads = emptyList(),
                forcedAttackSquads = 0,
                forcedDefenseSquads = 0,
                freeSquadsPlaced = 0,
                soloAssigned = 0,
                message = "No online non-spectator players available for matchmaking.",
            )
        }

        val attackLocked = plugin.teamManager.attackTeam
            .distinctBy(PlayerId::uuid)
            .filter { it.uuid in candidateUuids }
            .toMutableList()
        val defenseLocked = plugin.teamManager.defenseTeam
            .distinctBy(PlayerId::uuid)
            .filter { it.uuid in candidateUuids }
            .toMutableList()

        val attackAssignedUuids = attackLocked.map(PlayerId::uuid).toSet()
        val defenseAssignedUuids = defenseLocked.map(PlayerId::uuid).toSet()
        val assignedUuids = (attackAssignedUuids + defenseAssignedUuids).toMutableSet()

        val squadStates = buildSquadStates(
            responses = squadBackendClient.getSquadsByUsers(candidates.map(Player::getUniqueId)),
            candidateUuids = candidateUuids,
            attackAssignedUuids = attackAssignedUuids,
            defenseAssignedUuids = defenseAssignedUuids,
        )

        val assignedToAttack = mutableListOf<PlayerId>()
        val assignedToDefense = mutableListOf<PlayerId>()

        squadStates.filter { it.state == SquadState.LOCKED_ATTACK }.forEach { squad ->
            squad.unassignedMembers.forEach { member ->
                if (assignedUuids.add(member.uuid)) {
                    attackLocked.add(member)
                    assignedToAttack.add(member)
                }
            }
        }

        squadStates.filter { it.state == SquadState.LOCKED_DEFENSE }.forEach { squad ->
            squad.unassignedMembers.forEach { member ->
                if (assignedUuids.add(member.uuid)) {
                    defenseLocked.add(member)
                    assignedToDefense.add(member)
                }
            }
        }

        val freeSquads = squadStates
            .filter { it.state == SquadState.UNASSIGNED }
            .shuffled(Random.Default)
            .sortedByDescending { it.onlineMembers.size }

        freeSquads.forEach { squad ->
            val targetTeam = pickPreferredTeam(
                attackSize = attackLocked.size,
                defenseSize = defenseLocked.size,
                blockSize = squad.onlineMembers.size,
            )
            when (targetTeam) {
                SvoTeam.Attack -> squad.onlineMembers.forEach { member ->
                    if (assignedUuids.add(member.uuid)) {
                        attackLocked.add(member)
                        assignedToAttack.add(member)
                    }
                }
                SvoTeam.Defense -> squad.onlineMembers.forEach { member ->
                    if (assignedUuids.add(member.uuid)) {
                        defenseLocked.add(member)
                        assignedToDefense.add(member)
                    }
                }
                SvoTeam.Spectators -> error("Spectators are not valid matchmaking targets")
            }
        }

        val squadMemberUuids = squadStates
            .flatMap { it.onlineMembers }
            .map(PlayerId::uuid)
            .toSet()

        val soloPool = buildList {
            addAll(
                squadStates
                    .filter { it.state == SquadState.BROKEN }
                    .flatMap { it.unassignedMembers },
            )
            addAll(
                candidates
                    .map(Player::toPlayerId)
                    .filter { playerId ->
                        playerId.uuid !in assignedUuids && playerId.uuid !in squadMemberUuids
                    },
            )
        }
            .distinctBy(PlayerId::uuid)
            .shuffled(Random.Default)

        soloPool.forEach { playerId ->
            when {
                attackLocked.size < defenseLocked.size -> {
                    attackLocked.add(playerId)
                    assignedToAttack.add(playerId)
                }
                defenseLocked.size < attackLocked.size -> {
                    defenseLocked.add(playerId)
                    assignedToDefense.add(playerId)
                }
                else -> {
                    attackLocked.add(playerId)
                    assignedToAttack.add(playerId)
                }
            }
            assignedUuids.add(playerId.uuid)
        }

        assignedToAttack.forEach { playerId -> plugin.teamManager.addToTeam(playerId, SvoTeam.Attack) }
        assignedToDefense.forEach { playerId -> plugin.teamManager.addToTeam(playerId, SvoTeam.Defense) }

        return MatchmakingResult(
            cleanup = cleanup,
            finalAttackSize = attackLocked.size,
            finalDefenseSize = defenseLocked.size,
            assignedToAttack = assignedToAttack,
            assignedToDefense = assignedToDefense,
            brokenSquads = squadStates.filter { it.state == SquadState.BROKEN }.map { it.name },
            forcedAttackSquads = squadStates.count { it.state == SquadState.LOCKED_ATTACK },
            forcedDefenseSquads = squadStates.count { it.state == SquadState.LOCKED_DEFENSE },
            freeSquadsPlaced = freeSquads.size,
            soloAssigned = soloPool.size,
            message = "Team matchmaking completed.",
        )
    }

    private fun cleanupOfflineAssignments(plugin: SvoVelocityPlugin): OfflineCleanupResult {
        val onlineUuids = plugin.server.allPlayers.map(Player::getUniqueId).toSet()

        val attackBefore = plugin.teamManager.attackTeam.size
        val defenseBefore = plugin.teamManager.defenseTeam.size
        val spectatorsBefore = plugin.teamManager.spectatorsTeam.size

        plugin.teamManager.attackTeam.removeIf { it.uuid !in onlineUuids }
        plugin.teamManager.defenseTeam.removeIf { it.uuid !in onlineUuids }
        plugin.teamManager.spectatorsTeam.removeIf { it.uuid !in onlineUuids }

        return OfflineCleanupResult(
            attackRemoved = attackBefore - plugin.teamManager.attackTeam.size,
            defenseRemoved = defenseBefore - plugin.teamManager.defenseTeam.size,
            spectatorsRemoved = spectatorsBefore - plugin.teamManager.spectatorsTeam.size,
        )
    }

    private fun buildSquadStates(
        responses: List<SquadByUsersResponse>,
        candidateUuids: Set<UUID>,
        attackAssignedUuids: Set<UUID>,
        defenseAssignedUuids: Set<UUID>,
    ): List<ResolvedSquad> {
        return responses.mapNotNull { response ->
            val onlineMembers = response.matchedUsers
                .mapNotNull { user -> runCatching { UUID.fromString(user.id) }.getOrNull() }
                .filter { it in candidateUuids }
                .distinct()
                .map(::PlayerId)

            if (onlineMembers.size < 2) return@mapNotNull null

            val attackCount = onlineMembers.count { it.uuid in attackAssignedUuids }
            val defenseCount = onlineMembers.count { it.uuid in defenseAssignedUuids }
            val unassignedMembers = onlineMembers.filter { member ->
                member.uuid !in attackAssignedUuids && member.uuid !in defenseAssignedUuids
            }

            val state = when {
                attackCount > 0 && defenseCount > 0 -> SquadState.BROKEN
                attackCount > 0 -> SquadState.LOCKED_ATTACK
                defenseCount > 0 -> SquadState.LOCKED_DEFENSE
                else -> SquadState.UNASSIGNED
            }

            ResolvedSquad(
                name = response.squad.name,
                onlineMembers = onlineMembers,
                unassignedMembers = unassignedMembers,
                state = state,
            )
        }
    }

    private fun pickPreferredTeam(attackSize: Int, defenseSize: Int, blockSize: Int): SvoTeam {
        val attackPenalty = placementPenalty(attackSize + blockSize, defenseSize)
        val defensePenalty = placementPenalty(attackSize, defenseSize + blockSize) + 1
        return if (attackPenalty <= defensePenalty) SvoTeam.Attack else SvoTeam.Defense
    }

    private fun placementPenalty(attackAfter: Int, defenseAfter: Int): Int {
        val diff = abs(attackAfter - defenseAfter)
        val overflowPenalty = if (diff > 2) 1000 + diff * 100 else diff * 10
        val attackBias = if (attackAfter >= defenseAfter) 0 else 5
        return overflowPenalty + attackBias
    }
}

data class MatchmakingResult(
    val cleanup: OfflineCleanupResult,
    val finalAttackSize: Int,
    val finalDefenseSize: Int,
    val assignedToAttack: List<PlayerId>,
    val assignedToDefense: List<PlayerId>,
    val brokenSquads: List<String>,
    val forcedAttackSquads: Int,
    val forcedDefenseSquads: Int,
    val freeSquadsPlaced: Int,
    val soloAssigned: Int,
    val message: String,
)

data class OfflineCleanupResult(
    val attackRemoved: Int,
    val defenseRemoved: Int,
    val spectatorsRemoved: Int,
) {
    val totalRemoved: Int
        get() = attackRemoved + defenseRemoved + spectatorsRemoved
}

private data class ResolvedSquad(
    val name: String,
    val onlineMembers: List<PlayerId>,
    val unassignedMembers: List<PlayerId>,
    val state: SquadState,
)

private enum class SquadState {
    UNASSIGNED,
    LOCKED_ATTACK,
    LOCKED_DEFENSE,
    BROKEN,
}
