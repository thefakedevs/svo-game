package ru.lavafrai.svogame.velocity.command.sub

import com.mojang.brigadier.Command
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.velocitypowered.api.command.BrigadierCommand
import com.velocitypowered.api.command.CommandSource
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.velocity.Permission
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.command.api.Subcommand
import ru.lavafrai.svogame.velocity.hasAnyPermission

class ReloadConfigSubcommand : Subcommand {
    override fun getNode(plugin: SvoVelocityPlugin): LiteralArgumentBuilder<CommandSource> {
        return BrigadierCommand.literalArgumentBuilder("reloadconfig")
            .requires { s -> s.hasAnyPermission(Permission.ADMIN) }
            .executes {
                when (val r = plugin.reloadVelocityConfig()) {
                    is SvoVelocityPlugin.ConfigReloadResult.Success -> {
                        it.source.sendMessage(
                            Component.translatable("messages.config.reload.success").color(NamedTextColor.GREEN),
                        )
                        for (w in r.warnings) {
                            it.source.sendMessage(
                                Component.translatable("messages.config.reload.warning", Component.text(w))
                                    .color(NamedTextColor.YELLOW),
                            )
                        }
                    }
                    is SvoVelocityPlugin.ConfigReloadResult.Failure -> {
                        it.source.sendMessage(
                            Component.translatable("messages.config.reload.failure", Component.text(r.message))
                                .color(NamedTextColor.RED),
                        )
                    }
                }
                Command.SINGLE_SUCCESS
            }
    }
}
