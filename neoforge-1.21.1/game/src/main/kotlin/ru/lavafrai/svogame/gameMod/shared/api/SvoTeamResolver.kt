package ru.lavafrai.svogame.gameMod.shared.api

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.moderate.ModeratorManager
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.gameMod.shared.modes.GameModeRegistry
import java.util.concurrent.ConcurrentHashMap

/** A null team means a solo player. Observers do not belong to a shared team. */
data class SvoTeamAssignment @JvmOverloads constructor(
    val teamId: String? = null,
    val observer: Boolean = false,
) {
    init {
        require(teamId == null || (teamId.isNotBlank() && !observer))
    }

    companion object {
        @JvmField val SOLO = SvoTeamAssignment()
        @JvmField val OBSERVER = SvoTeamAssignment(observer = true)
    }
}

fun interface SvoTeamProvider {
    /** Called on the logical server thread. Use a stable group identifier, independent of display names. */
    fun resolve(player: ServerPlayer): SvoTeamAssignment
}

/** One source of team membership for server-side game systems, including custom modes and squads. */
object SvoTeamResolver {
    const val DEFAULT_MODE = "vanilla"
    private val providers = ConcurrentHashMap<String, SvoTeamProvider>()

    /** Keep the registration for the lifetime of the mode and close it when the provider is unloaded. */
    @JvmStatic
    fun register(modeId: String, provider: SvoTeamProvider): AutoCloseable {
        require(modeId.isNotBlank())
        check(providers.putIfAbsent(modeId, provider) == null) { "Team provider already registered for $modeId" }
        return AutoCloseable { providers.remove(modeId, provider) }
    }

    internal fun activeMatch(server: MinecraftServer): GameServerState.InGame? {
        val runtime = MatchRuntimeAccess.currentOrNull() ?: return null
        if (!runtime.isStateInitialized() || runtime.teams.server !== server) return null
        return runtime.state as? GameServerState.InGame
    }

    @JvmStatic
    fun activeMode(server: MinecraftServer): String = activeMatch(server)?.game?.modeId?.value ?: DEFAULT_MODE

    /** A temporary spectator camera or a guest without a roster entry must not grant scouting privileges. */
    @JvmStatic
    fun hasObserverAccess(player: ServerPlayer): Boolean {
        val game = activeMatch(player.server)?.game ?: return false
        if (ModeratorManager.isModerating(player)) return true
        if (game.modeId != GameModeIds.TRIGGER && game.modeId != GameModeIds.CTF) return false
        if (player.scoreboard.getPlayersTeam(player.scoreboardName)?.name != TeamManager.SPECTATOR_TEAM_NAME) return false
        return game.spectatorTeam.any { it.uuid == player.uuid }
    }

    @JvmStatic
    @JvmOverloads
    fun resolve(player: ServerPlayer, modeId: String = activeMode(player.server)): SvoTeamAssignment =
        resolve(player, modeId, null)

    /** At kickoff, listeners may see the match event before the runtime/scoreboard is ready.
     * A live match must never restore a removed player from a stale roster. */
    @JvmStatic
    fun resolveForMatch(player: ServerPlayer, game: OngoingGame?): SvoTeamAssignment {
        if (game == null) return resolve(player)
        val starting = game.takeIf { it.modeId == GameModeIds.CTF && activeMatch(player.server)?.game?.gameId != it.gameId }
        return resolve(player, game.modeId.value, starting)
    }

    @JvmStatic
    fun sameTeam(first: ServerPlayer, second: ServerPlayer): Boolean {
        if (first.uuid == second.uuid || first.server !== second.server) return false
        val mode = activeMode(first.server)
        val side = resolve(first, mode).teamId ?: return false
        return side == resolve(second, mode).teamId
    }

    private fun resolve(player: ServerPlayer, modeId: String, starting: OngoingGame?): SvoTeamAssignment {
        if (player.isSpectator) return SvoTeamAssignment.OBSERVER
        providers[modeId]?.let { return it.resolve(player) }

        val team = player.scoreboard.getPlayersTeam(player.scoreboardName)?.name
            ?: return when {
                starting == null -> SvoTeamAssignment.SOLO
                starting.attackTeam.any { it.uuid == player.uuid } -> SvoTeamAssignment(TeamManager.ATTACK_TEAM_NAME)
                starting.defenseTeam.any { it.uuid == player.uuid } -> SvoTeamAssignment(TeamManager.DEFENCE_TEAM_NAME)
                starting.spectatorTeam.any { it.uuid == player.uuid } -> SvoTeamAssignment.OBSERVER
                else -> SvoTeamAssignment.SOLO
            }
        if (team == TeamManager.SPECTATOR_TEAM_NAME || team == TeamManager.EXTRACTION_OBSERVERS_TEAM_NAME) {
            return SvoTeamAssignment.OBSERVER
        }
        val mode = GameModeRegistry.get(GameModeId(modeId))
        val id = if (mode == null) team else mode.scoreboardSide(team)
        return if (id == null) SvoTeamAssignment.SOLO else SvoTeamAssignment(id)
    }
}

