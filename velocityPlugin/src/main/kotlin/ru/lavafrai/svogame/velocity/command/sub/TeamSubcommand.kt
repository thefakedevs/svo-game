package ru.lavafrai.svogame.velocity.command.sub

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.velocitypowered.api.command.BrigadierCommand
import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.Player
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.command.suggestion.LobbyPlayerSuggestionProvider
import ru.lavafrai.svogame.velocity.command.api.Subcommand
import ru.lavafrai.svogame.velocity.command.suggestion.TeamNameSuggestion
import ru.lavafrai.svogame.velocity.util.toPlayerId
import kotlin.jvm.optionals.getOrNull

class TeamSubcommand : Subcommand {
    override fun getNode(plugin: SvoVelocityPlugin): LiteralArgumentBuilder<CommandSource> {
        val lobbyPlayerSuggestionProvider = LobbyPlayerSuggestionProvider(plugin)
        val teamNameSuggestion = TeamNameSuggestion()

        return BrigadierCommand.literalArgumentBuilder("team")
            .requires { source -> source is Player }
            .executes {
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
                .requires { source -> source is Player }
                .then(BrigadierCommand.requiredArgumentBuilder("team", StringArgumentType.string())
                    .suggests(teamNameSuggestion)
                    .executes {
                        val player = it.source as Player
                        val teamId = StringArgumentType.getString(it, "team")
                        val team = try {
                            plugin.teamManager.getTeamById(teamId)
                        } catch (e: IllegalStateException) {
                            val message = Component.translatable("team.error.unknown", Component.text(teamId)).color(NamedTextColor.RED)
                            it.source.sendMessage(message)
                            return@executes 0
                        }
                        plugin.teamManager.addToTeam(player.toPlayerId(), team)
                        val teamNameComponent = getTeamNameComponent(teamId)
                        val message = Component.translatable("team.joined", teamNameComponent).color(NamedTextColor.YELLOW)
                        it.source.sendMessage(message)
                        Command.SINGLE_SUCCESS
                    }
                )
            )
            .then(BrigadierCommand.literalArgumentBuilder("leave")
                .requires { source -> source is Player }
                .executes {
                    val player = it.source as Player
                    plugin.teamManager.removeFromTeams(player.toPlayerId())
                    val message = Component.translatable("team.leave").color(NamedTextColor.YELLOW)
                    it.source.sendMessage(message)
                    Command.SINGLE_SUCCESS
                }
            )
            .then(BrigadierCommand.literalArgumentBuilder("add")
                .then(BrigadierCommand.requiredArgumentBuilder("player", StringArgumentType.string())
                    .suggests(lobbyPlayerSuggestionProvider)
                    .then(BrigadierCommand.requiredArgumentBuilder("team", StringArgumentType.string())
                        .suggests(teamNameSuggestion)
                        .executes {
                            val source = it.source
                            val playerName = StringArgumentType.getString(it, "player")
                            val teamId = StringArgumentType.getString(it, "team")
                            val team = try {
                                plugin.teamManager.getTeamById(teamId)
                            } catch (e: IllegalStateException) {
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
