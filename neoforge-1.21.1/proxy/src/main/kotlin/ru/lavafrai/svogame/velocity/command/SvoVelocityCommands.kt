package ru.lavafrai.svogame.velocity.command

import com.velocitypowered.api.command.BrigadierCommand
import com.velocitypowered.api.command.CommandMeta
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.command.api.Subcommand
import ru.lavafrai.svogame.velocity.command.sub.CancelSubcommand
import ru.lavafrai.svogame.velocity.command.sub.EditStopSubcommand
import ru.lavafrai.svogame.velocity.command.sub.EditSubcommand
import ru.lavafrai.svogame.velocity.command.sub.InfoSubcommand
import ru.lavafrai.svogame.velocity.command.sub.ReloadConfigSubcommand
import ru.lavafrai.svogame.velocity.command.sub.SquadSubcommand
import ru.lavafrai.svogame.velocity.command.sub.StartSubcommand
import ru.lavafrai.svogame.velocity.command.sub.MatchmakeSubcommand
import ru.lavafrai.svogame.velocity.command.sub.TriggerSubcommand
import ru.lavafrai.svogame.velocity.command.sub.TeamSubcommand

class SvoVelocityCommands(
    val plugin: SvoVelocityPlugin,
) {
    private val subcommands: List<Subcommand> = listOf(
        InfoSubcommand(),
        TeamSubcommand(),
        StartSubcommand(),
        MatchmakeSubcommand,
        TriggerSubcommand(),
        EditSubcommand(),
        EditStopSubcommand(),
        CancelSubcommand(),
        SquadSubcommand(),
        ReloadConfigSubcommand(),
    )

    fun buildCommand(): BrigadierCommand {
        val root = BrigadierCommand.literalArgumentBuilder("svo")

        subcommands.forEach { sub ->
            root.then(sub.getNode(plugin))
        }

        return BrigadierCommand(root.build())
    }

    fun buildMeta(): CommandMeta {
        val meta = plugin.server.commandManager.metaBuilder("svo")
            .aliases("svogame")
            .build()
        return meta
    }

    fun register() {
        val command = buildCommand()
        val meta = buildMeta()
        plugin.server.commandManager.register(meta, command)
    }
}
