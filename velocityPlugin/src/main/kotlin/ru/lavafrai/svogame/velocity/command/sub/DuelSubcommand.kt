package ru.lavafrai.svogame.velocity.command.sub

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.velocitypowered.api.command.BrigadierCommand
import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.Player
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.command.api.Subcommand
import ru.lavafrai.svogame.velocity.duel.DuelStatsStore

class DuelSubcommand : Subcommand, KoinComponent {
    private val configHolder: VelocityConfigHolder by inject()
    private val duelStats: DuelStatsStore by inject()

    override fun getNode(plugin: SvoVelocityPlugin): LiteralArgumentBuilder<CommandSource> {
        return BrigadierCommand.literalArgumentBuilder("duel")
            .requires { configHolder.config.duel.enabled }
            .then(
                BrigadierCommand.literalArgumentBuilder("stats")
                    .executes {
                        val src = it.source
                        if (src !is Player) {
                            src.sendMessage(
                                Component.translatable("messages.duel.stats.console-need-name")
                                    .color(NamedTextColor.GRAY),
                            )
                            return@executes 0
                        }
                        val s = duelStats.getStats(src.uniqueId)
                        src.sendMessage(
                            Component.translatable(
                                "messages.duel.stats.self",
                                Component.text(s.gamesPlayed),
                                Component.text(s.wins),
                                Component.text(s.losses),
                                Component.text(s.winRatePercent()),
                            ).color(NamedTextColor.GREEN),
                        )
                        Command.SINGLE_SUCCESS
                    }
                    .then(
                        BrigadierCommand.requiredArgumentBuilder("player", StringArgumentType.string())
                            .executes { ctx ->
                                val name = StringArgumentType.getString(ctx, "player")
                                val target = plugin.server.getPlayer(name).orElse(null)
                                    ?: plugin.server.allPlayers.find { it.username.equals(name, ignoreCase = true) }
                                if (target == null) {
                                    ctx.source.sendMessage(
                                        Component.translatable(
                                            "messages.duel.stats.not-found",
                                            Component.text(name),
                                        ).color(NamedTextColor.RED),
                                    )
                                    return@executes 0
                                }
                                val s = duelStats.getStats(target.uniqueId)
                                ctx.source.sendMessage(
                                    Component.translatable(
                                        "messages.duel.stats.other",
                                        Component.text(target.username),
                                        Component.text(s.gamesPlayed),
                                        Component.text(s.wins),
                                        Component.text(s.losses),
                                        Component.text(s.winRatePercent()),
                                    ).color(NamedTextColor.GREEN),
                                )
                                Command.SINGLE_SUCCESS
                            },
                    ),
            )
    }
}
