package ru.lavafrai.svogame.velocity.command.sub

import com.mojang.brigadier.Command
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.velocitypowered.api.command.CommandSource
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.velocity.Permission
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.command.api.Subcommand
import ru.lavafrai.svogame.velocity.hasAnyPermission

class StartSubcommand : Subcommand {
    override fun getNode(plugin: SvoVelocityPlugin): LiteralArgumentBuilder<CommandSource> {
        return com.velocitypowered.api.command.BrigadierCommand.literalArgumentBuilder("start")
            .requires { s -> s.hasAnyPermission(Permission.ADMIN) }
            .executes {
                if (!plugin.isIdle()) {
                    val message = Component.translatable("team.join.error.not_idle").color(NamedTextColor.RED)
                    it.source.sendMessage(message)
                    return@executes 0
                }

                plugin.startGame()


                Command.SINGLE_SUCCESS
            }
    }
}

