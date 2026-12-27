package ru.lavafrai.svogame.velocity.command.sub

import com.mojang.brigadier.arguments.IntegerArgumentType
import com.velocitypowered.api.command.BrigadierCommand
import com.velocitypowered.api.command.CommandSource
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.velocity.*
import ru.lavafrai.svogame.velocity.command.api.Subcommand
import ru.lavafrai.svogame.velocity.matchmaking.MatchmakingResult
import kotlin.jvm.optionals.getOrNull

object MatchmakeSubcommand : Subcommand {
    override fun getNode(plugin: SvoVelocityPlugin) = BrigadierCommand.literalArgumentBuilder("mm")
        .requires { it.hasAnyPermission(Permission.TEAM_MANAGE) }
        .executes { help(it.source) }
        .then(BrigadierCommand.literalArgumentBuilder("ctf")
            .executes { classic(plugin, it.source) })
        .then(BrigadierCommand.literalArgumentBuilder("trigger")
            .executes { help(it.source) }
            .then(BrigadierCommand.requiredArgumentBuilder("sides", IntegerArgumentType.integer(2, 3))
                .suggests { _, builder -> builder.suggest(2).suggest(3).buildFuture() }
                .executes { plugin.triggerLobby.form(it.source, IntegerArgumentType.getInteger(it, "sides")) }))

    private fun help(source: CommandSource): Int {
        source.sendMessage(Component.text("Выберите режим распределения", NamedTextColor.GOLD))
        for (command in listOf("/svo mm trigger 2", "/svo mm trigger 3", "/svo mm ctf")) {
            source.sendMessage(Component.text(command, NamedTextColor.AQUA)
                .clickEvent(ClickEvent.suggestCommand(command)))
        }
        return 1
    }

    private fun classic(plugin: SvoVelocityPlugin, source: CommandSource) =
        plugin.triggerLobby.formClassic(source) { result ->
            source.sendMessage(buildMatchmakingResultComponent(plugin, result))
        }

    private fun buildMatchmakingResultComponent(
        plugin: SvoVelocityPlugin,
        result: MatchmakingResult,
    ): Component {
        val attackNames = result.assignedToAttack
            .mapNotNull { plugin.server.getPlayer(it.uuid).getOrNull()?.username }
            .sortedBy { it.lowercase() }
        val defenseNames = result.assignedToDefense
            .mapNotNull { plugin.server.getPlayer(it.uuid).getOrNull()?.username }
            .sortedBy { it.lowercase() }

        var component = Component.text("Team matchmaking complete", NamedTextColor.GOLD)
            .append(Component.newline())
            .append(
                Component.text(
                    "Attack ${result.finalAttackSize} vs Defense ${result.finalDefenseSize}",
                    NamedTextColor.YELLOW,
                ),
            )
            .append(Component.newline())

        if (result.cleanup.totalRemoved > 0) {
            component = component.append(
                Component.text(
                    "Removed offline assignments: ${result.cleanup.totalRemoved} " +
                        "(A:${result.cleanup.attackRemoved}, D:${result.cleanup.defenseRemoved}, S:${result.cleanup.spectatorsRemoved})",
                    NamedTextColor.GRAY,
                ),
            ).append(Component.newline())
        }

        component = component
            .append(
                Component.text(
                    "Forced squads -> attack: ${result.forcedAttackSquads}, defense: ${result.forcedDefenseSquads}, free squads placed: ${result.freeSquadsPlaced}, solos assigned: ${result.soloAssigned}",
                    NamedTextColor.GRAY,
                ),
            )
            .append(Component.newline())

        if (result.brokenSquads.isNotEmpty()) {
            component = component
                .append(Component.text("Broken squads treated as solo: ", NamedTextColor.RED))
                .append(Component.text(result.brokenSquads.sorted().joinToString(", "), NamedTextColor.YELLOW))
                .append(Component.newline())
        }

        component = component
            .append(buildAssignmentLine("Added to attack", attackNames, NamedTextColor.RED))
            .append(Component.newline())
            .append(buildAssignmentLine("Added to defense", defenseNames, NamedTextColor.BLUE))

        return component
    }

    private fun buildAssignmentLine(
        label: String,
        usernames: List<String>,
        color: NamedTextColor,
    ): Component {
        return if (usernames.isEmpty()) {
            Component.text("$label: none", NamedTextColor.GRAY)
        } else {
            Component.text("$label (${usernames.size}): ", NamedTextColor.GRAY)
                .append(
                    usernames
                        .map { Component.text(it, color) }
                        .reduce { acc, component -> acc.append(Component.text(", ", NamedTextColor.DARK_GRAY)).append(component) },
                )
        }
    }
}
