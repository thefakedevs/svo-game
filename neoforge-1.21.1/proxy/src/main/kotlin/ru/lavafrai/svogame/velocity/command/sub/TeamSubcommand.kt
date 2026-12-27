package ru.lavafrai.svogame.velocity.command.sub

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.velocitypowered.api.command.BrigadierCommand
import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.Player
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.velocity.Permission
import ru.lavafrai.svogame.velocity.TriggerLobby
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.command.api.Subcommand
import ru.lavafrai.svogame.velocity.command.suggestion.LobbyPlayerSuggestionProvider
import ru.lavafrai.svogame.velocity.command.suggestion.TeamNameSuggestion
import ru.lavafrai.svogame.velocity.connector.GameServerConnector
import ru.lavafrai.svogame.velocity.hasAnyPermission
import ru.lavafrai.svogame.velocity.util.toPlayerId
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.SvoGameStatus
import kotlin.jvm.optionals.getOrNull

class TeamSubcommand : Subcommand, KoinComponent {

    override fun getNode(plugin: SvoVelocityPlugin): LiteralArgumentBuilder<CommandSource> {
        val lobbyPlayerSuggestionProvider = LobbyPlayerSuggestionProvider(plugin)
        val teamNameSuggestion = TeamNameSuggestion(plugin)
        val attackDefenseRatio = 1.0..9.0/6.0


        return BrigadierCommand.literalArgumentBuilder("team")
            .requires { source -> source is Player }
            .executes {
                if (plugin.triggerLobby.roster() != null) {
                    val side = plugin.triggerLobby.side((it.source as Player).uniqueId)
                    it.source.sendMessage(Component.text(side?.let { id ->
                        ru.lavafrai.svogame.velocity.TriggerLobby.display(id)
                    } ?: "Вы пока не в составе trigger"))
                    return@executes 1
                }
                val team = plugin.teamManager.getPlayerTeam((it.source as Player).toPlayerId())
                val message = if (team != null) {
                    val teamId = plugin.teamManager.getIdByTeam(team)
                    val teamNameComponent = getTeamNameComponent(teamId)
                    Component.translatable("team.info.current", teamNameComponent).color(NamedTextColor.YELLOW)
                } else {
                    Component.translatable("team.info.no_team").color(NamedTextColor.YELLOW)
                }
                it.source.sendMessage(message)
                Command.SINGLE_SUCCESS
            }
            .then(BrigadierCommand.literalArgumentBuilder("join")
                .requires { source ->
                    source is Player && source.hasAnyPermission(
                        if (plugin.triggerLobby.roster() != null) Permission.TEAM_MANAGE else Permission.TEAM_MANAGE_SELF
                    )
                }
                .then(BrigadierCommand.requiredArgumentBuilder("team", StringArgumentType.string())
                    .suggests(teamNameSuggestion)
                    .executes {
                        val player = it.source as Player
                        val teamId = StringArgumentType.getString(it, "team")
                        if (plugin.triggerLobby.roster() != null) {
                            return@executes plugin.triggerLobby.assign(player, player.username, teamId.lowercase(), TriggerLobby.Assignment.JOIN)
                        }
                        if (plugin.triggerLobby.pending) return@executes plugin.triggerLobby.waitForEdit(it.source)
                        if (!plugin.isIdle()) {
                            val message = Component.translatable("team.join.error.not_idle").color(NamedTextColor.RED)
                            it.source.sendMessage(message)
                            return@executes 0
                        }
                        val team = try {
                            plugin.teamManager.getTeamById(teamId)
                        } catch (_: IllegalStateException) {
                            val message = Component.translatable("team.error.unknown", Component.text(teamId))
                                .color(NamedTextColor.RED)
                            it.source.sendMessage(message)
                            return@executes 0
                        }

                        if (teamId.equals("spectators", ignoreCase = true)) {
                            plugin.teamManager.removeFromTeams(player.toPlayerId())
                            plugin.teamManager.addToTeam(player.toPlayerId(), team)
                            val teamNameComponent = getTeamNameComponent(teamId)
                            val message = Component.translatable("team.joined", teamNameComponent).color(NamedTextColor.YELLOW)
                            it.source.sendMessage(message)
                            return@executes Command.SINGLE_SUCCESS
                        }

                        val playerId = player.toPlayerId()
                        var attackCount = plugin.teamManager.attackTeam.size
                        var defenseCount = plugin.teamManager.defenseTeam.size
                        if (plugin.teamManager.attackTeam.contains(playerId)) {
                            attackCount -= 1
                        } else if (plugin.teamManager.defenseTeam.contains(playerId)) {
                            defenseCount -= 1
                        }

                        if (teamId.equals("defense", ignoreCase = true)) {
                            defenseCount += 1
                        }
                        if (teamId.equals("attack", ignoreCase = true)) {
                            attackCount += 1
                        }

                        val ratio = if (defenseCount == 0) {
                            Double.MAX_VALUE
                        } else {
                            attackCount.toDouble() / defenseCount.toDouble()
                        }

                        val diff = kotlin.math.abs(attackCount - defenseCount)

                        if (ratio in attackDefenseRatio || diff <= 1) {
                            plugin.teamManager.removeFromTeams(playerId)
                            plugin.teamManager.addToTeam(playerId, team)

                            val teamNameComponent = getTeamNameComponent(teamId)
                            val message = Component.translatable("team.joined", teamNameComponent).color(NamedTextColor.YELLOW)
                            it.source.sendMessage(message)

                            return@executes Command.SINGLE_SUCCESS
                        } else {
                            val message = Component.translatable(
                                "team.join.error.ratio",
                                Component.text(attackDefenseRatio.start),
                                Component.text(attackDefenseRatio.endInclusive)
                            ).color(NamedTextColor.RED)

                            it.source.sendMessage(message)
                            return@executes 0
                        }
                    }
                )
            )
            .then(BrigadierCommand.literalArgumentBuilder("leave")
                .requires { source ->
                    source is Player && source.hasAnyPermission(
                        if (plugin.triggerLobby.roster() != null) Permission.TEAM_MANAGE else Permission.TEAM_MANAGE_SELF
                    )
                }
                .executes {
                    if (plugin.triggerLobby.pending) return@executes plugin.triggerLobby.waitForEdit(it.source)
                    if (plugin.triggerLobby.roster() != null) return@executes plugin.triggerLobby.remove(it.source, it.source as Player)
                    if (!plugin.isIdle()) {
                        val message = Component.translatable("team.join.error.not_idle").color(NamedTextColor.RED)
                        it.source.sendMessage(message)
                        return@executes 0
                    }
                    val player = it.source as Player
                    plugin.teamManager.removeFromTeams(player.toPlayerId())
                    val message = Component.translatable("team.leave").color(NamedTextColor.YELLOW)
                    it.source.sendMessage(message)
                    Command.SINGLE_SUCCESS
                }
            )
            .then(BrigadierCommand.literalArgumentBuilder("add")
                .requires { source -> source.hasAnyPermission(Permission.TEAM_MANAGE) && source is Player }
                .then(BrigadierCommand.requiredArgumentBuilder("player", StringArgumentType.string())
                    .suggests(lobbyPlayerSuggestionProvider)
                    .then(BrigadierCommand.requiredArgumentBuilder("team", StringArgumentType.string())
                        .suggests(teamNameSuggestion)
                        .executes {
                            val source = it.source
                            val playerName = StringArgumentType.getString(it, "player")
                            val teamId = StringArgumentType.getString(it, "team")
                            if (plugin.triggerLobby.roster() != null)
                                return@executes plugin.triggerLobby.assign(source, playerName, teamId.lowercase(), TriggerLobby.Assignment.JOIN)
                            if (plugin.triggerLobby.pending) return@executes plugin.triggerLobby.waitForEdit(it.source)
                            val team = try {
                                plugin.teamManager.getTeamById(teamId)
                            } catch (_: IllegalStateException) {
                                val message = Component.translatable("team.error.unknown", Component.text(teamId)).color(NamedTextColor.RED)
                                source.sendMessage(message)
                                return@executes 0
                            }
                            val player = plugin.server.getPlayer(playerName).getOrNull()
                            if (player == null) {
                                val message = Component.translatable("player.unknown", Component.text(playerName)).color(NamedTextColor.RED)
                                source.sendMessage(message)
                                return@executes 0
                            }

                            // Handle case when game is in progress
                            if (plugin.isInGame()) {
                                val connector: GameServerConnector by inject()
                                plugin.pluginScope.launch {
                                    try {
                                        // Send request to game server to add player
                                        val result = connector.addPlayer(player.toPlayerId(), player.username, team)
                                        result.getOrThrow()

                                        // Add to team manager on proxy side
                                        plugin.teamManager.removeFromTeams(player.toPlayerId())
                                        plugin.teamManager.addToTeam(player.toPlayerId(), team)

                                        // Update the ongoing game in plugin's gameStatus
                                        val currentStatus = plugin.getStatus()
                                        if (currentStatus is SvoGameStatus.InGame) {
                                            val currentGame = currentStatus.ongoingGame
                                            val playerId = player.toPlayerId()
                                            val updatedGame = when (team) {
                                                SvoTeam.Attack -> currentGame.copy(
                                                    players = currentGame.players + playerId,
                                                    attackTeam = currentGame.attackTeam + playerId
                                                )
                                                SvoTeam.Defense -> currentGame.copy(
                                                    players = currentGame.players + playerId,
                                                    defenseTeam = currentGame.defenseTeam + playerId
                                                )
                                                SvoTeam.Spectators -> currentGame.copy(
                                                    players = currentGame.players + playerId,
                                                    spectatorTeam = currentGame.spectatorTeam + playerId
                                                )
                                            }
                                            plugin.updateGameStatus(SvoGameStatus.InGame(updatedGame))
                                        }

                                        // Transfer player to game server
                                        player.createConnectionRequest(plugin.gameServer).fireAndForget()

                                        val teamNameComponent = getTeamNameComponent(teamId)
                                        val message = Component.translatable("team.add", Component.text(player.username), teamNameComponent)
                                        source.sendMessage(message)
                                        if (player != source) {
                                            val personalMessage = Component.translatable("team.added", teamNameComponent)
                                            player.sendMessage(personalMessage)
                                        }
                                    } catch (e: Exception) {
                                        val errorMessage = Component.translatable("team.add.error", Component.text(e.message ?: "Unknown error"))
                                            .color(NamedTextColor.RED)
                                        source.sendMessage(errorMessage)
                                    }
                                }
                                return@executes Command.SINGLE_SUCCESS
                            }

                            // Normal case when game is idle
                            plugin.teamManager.removeFromTeams(player.toPlayerId())
                            plugin.teamManager.addToTeam(player.toPlayerId(), team)
                            val teamNameComponent = getTeamNameComponent(teamId)
                            val message = Component.translatable("team.add", Component.text(player.username), teamNameComponent)
                            source.sendMessage(message)
                            if (player != source) {
                                val personalMessage = Component.translatable("team.added", teamNameComponent)
                                player.sendMessage(personalMessage)
                            }
                            Command.SINGLE_SUCCESS
                        }
                    )
                )
            )
            .then(BrigadierCommand.literalArgumentBuilder("remove")
                .requires { source -> source.hasAnyPermission(Permission.TEAM_MANAGE) && source is Player }
                .then(BrigadierCommand.literalArgumentBuilder("all")
                    .executes {
                        val source = it.source
                        if (plugin.triggerLobby.pending) return@executes plugin.triggerLobby.waitForEdit(it.source)
                        if (plugin.triggerLobby.roster() != null) return@executes plugin.triggerLobby.wipe(source, notify = true)
                        if (!plugin.isIdle()) {
                            val message = Component.translatable("team.join.error.not_idle").color(NamedTextColor.RED)
                            source.sendMessage(message)
                            return@executes 0
                        }

                        val onlineHadTeam = plugin.server.allPlayers.filter { p ->
                            plugin.teamManager.getPlayerTeam(p.toPlayerId()) != null
                        }
                        plugin.teamManager.clearAllTeams()
                        onlineHadTeam.forEach { p ->
                            p.sendMessage(Component.translatable("team.removed"))
                        }

                        source.sendMessage(Component.translatable("team.remove.all").color(NamedTextColor.YELLOW))
                        Command.SINGLE_SUCCESS
                    }
                )
                .then(BrigadierCommand.requiredArgumentBuilder("player", StringArgumentType.string())
                    .suggests(lobbyPlayerSuggestionProvider)
                    .executes {
                        if (plugin.triggerLobby.pending) return@executes plugin.triggerLobby.waitForEdit(it.source)
                        if (!plugin.isIdle()) {
                            val message = Component.translatable("team.join.error.not_idle").color(NamedTextColor.RED)
                            it.source.sendMessage(message)
                            return@executes 0
                        }
                        val source = it.source
                        val playerName = StringArgumentType.getString(it, "player")
                        val player = plugin.server.getPlayer(playerName).getOrNull()
                        if (player == null) {
                            val message = Component.translatable("player.unknown", Component.text(playerName))
                                .color(NamedTextColor.RED)
                            source.sendMessage(message)
                            return@executes 0
                        }
                        if (plugin.triggerLobby.roster() != null) return@executes plugin.triggerLobby.remove(source, player)
                        plugin.teamManager.removeFromTeams(player.toPlayerId())
                        val message = Component.translatable("team.remove", Component.text(player.username))
                        source.sendMessage(message)
                        if (player != source) {
                            val personalMessage = Component.translatable("team.removed")
                            player.sendMessage(personalMessage)
                        }
                        Command.SINGLE_SUCCESS
                    }
                )
            )
            .then(BrigadierCommand.literalArgumentBuilder("wipe")
                .requires { source -> source.hasAnyPermission(Permission.TEAM_MANAGE) && source is Player }
                .executes {
                    if (plugin.triggerLobby.pending) return@executes plugin.triggerLobby.waitForEdit(it.source)
                    if (plugin.triggerLobby.roster() != null) return@executes plugin.triggerLobby.wipe(it.source, notify = false)
                    if (!plugin.isIdle()) {
                        val message = Component.translatable("team.join.error.not_idle").color(NamedTextColor.RED)
                        it.source.sendMessage(message)
                        return@executes 0
                    }

                    val attackCount = plugin.teamManager.attackTeam.size
                    val defenseCount = plugin.teamManager.defenseTeam.size
                    val spectatorsCount = plugin.teamManager.spectatorsTeam.size
                    plugin.teamManager.clearAllTeams()

                    it.source.sendMessage(
                        Component.text(
                            "All team lists were wiped: attack=$attackCount, defense=$defenseCount, spectators=$spectatorsCount",
                            NamedTextColor.YELLOW,
                        ),
                    )
                    Command.SINGLE_SUCCESS
                }
            )
            .then(BrigadierCommand.literalArgumentBuilder("swap")
                .requires { source -> source.hasAnyPermission(Permission.TEAM_MANAGE) && source is Player }
                .executes {
                    if (plugin.triggerLobby.pending) return@executes plugin.triggerLobby.waitForEdit(it.source)
                    if (plugin.triggerLobby.roster() != null) return@executes plugin.triggerLobby.swap(it.source)
                    if (!plugin.isIdle()) {
                        val message = Component.translatable("team.join.error.not_idle").color(NamedTextColor.RED)
                        it.source.sendMessage(message)
                        return@executes 0
                    }
                    plugin.teamManager.swapAttackAndDefense()
                    it.source.sendMessage(
                        Component.translatable("team.swap.success").color(NamedTextColor.YELLOW)
                    )
                    Command.SINGLE_SUCCESS
                }
            )
            .then(BrigadierCommand.literalArgumentBuilder("list")
                .executes {
                    val source = it.source
                    if (plugin.triggerLobby.roster() != null) return@executes plugin.triggerLobby.list(source)
                    val attackTeam = plugin.teamManager.attackTeam
                    val defenseTeam = plugin.teamManager.defenseTeam
                    val spectatorsTeam = plugin.teamManager.spectatorsTeam

                    val attackTeamComponent = getTeamNameComponent("attack")
                    val defenseTeamComponent = getTeamNameComponent("defense")
                    val spectatorsTeamComponent = getTeamNameComponent("spectators")

                    val attackOnlinePlayers = attackTeam.mapNotNull { member -> plugin.server.getPlayer(member.uuid).getOrNull() }
                    val defenseOnlinePlayers = defenseTeam.mapNotNull { member -> plugin.server.getPlayer(member.uuid).getOrNull() }
                    val spectatorsOnlinePlayers = spectatorsTeam.mapNotNull { member -> plugin.server.getPlayer(member.uuid).getOrNull() }

                    // Получаем всех игроков в командах
                    val playersInTeams = (attackOnlinePlayers + defenseOnlinePlayers + spectatorsOnlinePlayers).toSet()

                    // Получаем всех игроков на лобби-сервере, которые не в командах
                    val playersWithoutTeam = plugin.lobbyServer.playersConnected
                        .filter { player -> player !in playersInTeams }
                        .sortedBy { it.username }

                    val component = Component.translatable("team.list.header").color(NamedTextColor.GOLD)
                        .append(Component.newline())
                        .append(buildOnlineTeamComponent(attackTeamComponent, attackOnlinePlayers))
                        .append(buildOnlineTeamComponent(defenseTeamComponent, defenseOnlinePlayers))
                        .append(buildOnlineTeamComponent(spectatorsTeamComponent, spectatorsOnlinePlayers))
                        .append(buildPlayersWithoutTeamComponent(playersWithoutTeam))

                    source.sendMessage(component)

                    Command.SINGLE_SUCCESS
                })
            .then(BrigadierCommand.literalArgumentBuilder("shuffle")
            .requires { source -> source.hasAnyPermission(Permission.TEAM_MANAGE) && source is Player }
            .executes {
                val source = it.source
                if (plugin.triggerLobby.pending) return@executes plugin.triggerLobby.waitForEdit(it.source)
                if (plugin.triggerLobby.roster() != null) return@executes plugin.triggerLobby.shuffle(source)
                if (!plugin.isIdle()) {
                    val message = Component.translatable("team.shuffle.error.not_idle").color(NamedTextColor.RED)
                    source.sendMessage(message)
                    return@executes 0
                }

                val players = plugin.teamManager.playersNotInTeams().toMutableList()

                val shuffledPlayers = players.shuffled()
                val totalSize = shuffledPlayers.size
                val maxDefenseSize = (totalSize * 0.4).toInt()
                val newAttackTeam = shuffledPlayers.subList(0, totalSize - maxDefenseSize)
                val newDefenseTeam = shuffledPlayers.subList(totalSize - maxDefenseSize, totalSize)

                newAttackTeam.forEach { playerId ->
                    val p = plugin.server.getPlayer(playerId.uuid).getOrNull() ?: return@forEach
                    val teamNameComponent = getTeamNameComponent("attack")
                    p.sendMessage(Component.translatable("team.added", teamNameComponent))
                    plugin.teamManager.removeFromTeams(p.toPlayerId())
                    plugin.teamManager.addToTeam(p.toPlayerId(), plugin.teamManager.getTeamById("attack"))
                }

                newDefenseTeam.forEach { playerId ->
                    val p = plugin.server.getPlayer(playerId.uuid).getOrNull() ?: return@forEach
                    val teamNameComponent = getTeamNameComponent("defense")
                    p.sendMessage(Component.translatable("team.added", teamNameComponent))
                    plugin.teamManager.removeFromTeams(p.toPlayerId())
                    plugin.teamManager.addToTeam(p.toPlayerId(), plugin.teamManager.getTeamById("defense"))
                }

                val message = Component.translatable("team.shuffle.success").color(NamedTextColor.YELLOW)
                source.sendMessage(message)
                Command.SINGLE_SUCCESS
            }
            )
    }

    private fun buildOnlineTeamComponent(
        teamNameComponent: Component,
        onlinePlayers: List<Player>
    ): Component {
        val playersComponents = onlinePlayers.map { player ->
            Component.text(player.username).color(NamedTextColor.GREEN)
        }
        val teamComponent = if (playersComponents.isEmpty()) {
            teamNameComponent.append(Component.text(": ").append(Component.translatable("team.list.no_players").color(NamedTextColor.RED)))
        } else {
            teamNameComponent.append(Component.text(" (${playersComponents.size})"))
            .append(Component.text(": "))
                .append(playersComponents.reduce { acc, component -> acc.append(Component.text(", ")).append(component) })
        }
        return teamComponent.append(Component.newline())
    }

    private fun buildPlayersWithoutTeamComponent(players: List<Player>): Component {
        if (players.isEmpty()) {
            return Component.empty()
        }

        val playersComponents = players.map { player ->
            Component.text(player.username).color(NamedTextColor.YELLOW)
        }

        val noTeamLabel = Component.translatable("team.list.no_team").color(NamedTextColor.GRAY)
        return noTeamLabel
            .append(Component.text(" (${playersComponents.size})"))
            .append(Component.text(": "))
            .append(playersComponents.reduce { acc, component -> acc.append(Component.text(", ")).append(component) })
            .append(Component.newline())
    }

    private fun getTeamNameComponent(teamId: String): Component {
        return when (teamId.lowercase()) {
            "attack" -> Component.translatable("team.name.attack").color(NamedTextColor.RED)
            "defense" -> Component.translatable("team.name.defense").color(NamedTextColor.BLUE)
            "spectators" -> Component.translatable("team.name.spectators").color(NamedTextColor.GRAY)
            else -> Component.text(teamId).color(NamedTextColor.DARK_PURPLE)
        }
    }
}
