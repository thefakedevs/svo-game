package ru.lavafrai.svogame.gameMod.ctf.usecases

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.GameType
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.data.withGame
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest

/** Owns CTF roster mutation and immediate online-player preparation. */
class CtfPlayerRosterUseCase(
    private val server: MinecraftServer,
    private val teams: TeamManager,
    private val logger: Logger,
    private val spawn: CtfSpawnUseCase,
    private val transition: (GameServerState) -> Unit,
) {
    fun prepareWorld(game: OngoingGame) {
        teams.prepareTeams()
        // Already connected participants do not fire another PlayerLoggedInEvent.
        // Guests get the same spectator status as someone connecting after kickoff.
        for (player in server.playerList.players.toList()) {
            val side = rosterTeam(player, game)
            teams.addPlayerToTeam(player, side)
            prepareOnlinePlayer(player, side, game)
        }
    }

    fun prepareExistingPlayer(player: ServerPlayer, game: OngoingGame) {
        if (game.players.none { it.uuid == player.uuid }) {
            teams.addPlayerToTeam(player, SvoTeam.Spectators)
        } else if (teams.getPlayerTeam(player) == null) {
            teams.addPlayerToTeam(player, rosterTeam(player, game))
        }
        prepareOnlinePlayer(player, teams.getPlayerTeam(player), game)
    }

    fun addPlayer(currentState: GameServerState.InGame, request: AddPlayerRequest): Result<Unit> {
        val game = currentState.game
        val playerId = request.player
        val team = request.team

        if (game.players.any { it.uuid == playerId.uuid }) {
            logger.warn("Player ${playerId.uuid} is already in the game")
            return Result.failure(IllegalStateException("Player is already in the game"))
        }

        val updatedGame = when (team) {
            SvoTeam.Attack -> game.copy(players = game.players + playerId, attackTeam = game.attackTeam + playerId)
            SvoTeam.Defense -> game.copy(players = game.players + playerId, defenseTeam = game.defenseTeam + playerId)
            SvoTeam.Spectators -> game.copy(players = game.players + playerId, spectatorTeam = game.spectatorTeam + playerId)
        }

        transition(currentState.withGame(updatedGame))
        val player = server.playerList.getPlayer(playerId.uuid)
        if (player != null) {
            teams.addPlayerToTeam(player, team)
            prepareOnlinePlayer(player, team, updatedGame)
            logger.info("Player ${player.name.string} prepared and teleported to spawn for team ${team.name}")
        } else {
            teams.addPlayerToTeamByName(request.playerName, team)
            logger.info("Player ${request.playerName} added to game but is not online yet — team pre-assigned, will be prepared on join")
        }
        logger.info("Player ${playerId.uuid} successfully added to team ${team.name}")
        return Result.success(Unit)
    }

    private fun rosterTeam(player: ServerPlayer, game: OngoingGame): SvoTeam = when {
        game.players.none { it.uuid == player.uuid } -> SvoTeam.Spectators
        game.attackTeam.any { it.uuid == player.uuid } -> SvoTeam.Attack
        game.defenseTeam.any { it.uuid == player.uuid } -> SvoTeam.Defense
        else -> SvoTeam.Spectators
    }

    fun prepareOnlinePlayer(player: ServerPlayer, team: SvoTeam?, game: OngoingGame) {
        player.heal(20.0f)
        player.foodData.foodLevel = 20
        player.removeAllEffects()
        if (team == SvoTeam.Spectators) {
            player.setGameMode(GameType.SPECTATOR)
        } else if (team != null && player.isSpectator) {
            // A spectator can be added to the active roster without reconnecting.
            player.setGameMode(if (server.defaultGameType == GameType.ADVENTURE) GameType.ADVENTURE else GameType.SURVIVAL)
        }
        spawn.teleportPlayerToSpawn(player, game)
    }
}
