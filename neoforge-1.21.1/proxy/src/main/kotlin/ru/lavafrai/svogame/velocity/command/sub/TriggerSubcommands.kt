package ru.lavafrai.svogame.velocity.command.sub

import com.mojang.brigadier.arguments.StringArgumentType
import com.velocitypowered.api.command.BrigadierCommand
import ru.lavafrai.svogame.shared.models.match.TriggerSides
import ru.lavafrai.svogame.velocity.*
import ru.lavafrai.svogame.velocity.command.api.Subcommand

class TriggerSubcommand : Subcommand {
    override fun getNode(plugin: SvoVelocityPlugin) = BrigadierCommand.literalArgumentBuilder("trigger")
        .executes { plugin.triggerLobby.list(it.source) }
        .then(BrigadierCommand.literalArgumentBuilder("list").executes { plugin.triggerLobby.list(it.source) })
        .then(BrigadierCommand.literalArgumentBuilder("clear")
            .requires { it.hasAnyPermission(Permission.TEAM_MANAGE) }
            .executes { plugin.triggerLobby.clear(it.source) })
        .then(assign(plugin, "pin"))
        .then(assign(plugin, "add"))
        .then(assign(plugin, "switch"))

    private fun assign(plugin: SvoVelocityPlugin, op: String) = BrigadierCommand.literalArgumentBuilder(op)
        .requires { it.hasAnyPermission(Permission.TEAM_MANAGE) }
        .then(BrigadierCommand.requiredArgumentBuilder("player", StringArgumentType.word())
            .suggests { _, builder ->
                plugin.server.allPlayers.map { it.username }.filter { it.startsWith(builder.remaining, true) }.forEach { builder.suggest(it) }
                builder.buildFuture()
            }
            .then(BrigadierCommand.requiredArgumentBuilder("side", StringArgumentType.word())
                .suggests { _, builder ->
                    val sides = if (op == "pin") TriggerSides.names.keys.toList() + TriggerSides.OBSERVER
                        else plugin.triggerLobby.roster()?.sides.orEmpty().map { it.id } + TriggerSides.OBSERVER
                    (if (op != "switch") sides + "auto" else sides).filter { it.startsWith(builder.remaining) }.forEach { builder.suggest(it) }
                    builder.buildFuture()
                }
                .executes {
                    val name = StringArgumentType.getString(it, "player")
                    val side = StringArgumentType.getString(it, "side")
                    if (op == "pin") plugin.triggerLobby.pin(it.source, name, side)
                    else plugin.triggerLobby.assign(it.source, name, side,
                        if (op == "switch") TriggerLobby.Assignment.SWITCH else TriggerLobby.Assignment.ADD)
                }))
}
