package ru.lavafrai.svogame.velocity.command.sub

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.velocitypowered.api.command.BrigadierCommand
import com.velocitypowered.api.command.CommandSource
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.velocity.Permission
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.command.api.Subcommand
import ru.lavafrai.svogame.velocity.hasAnyPermission

class StartSubcommand : Subcommand {
    override fun getNode(plugin: SvoVelocityPlugin): LiteralArgumentBuilder<CommandSource> {
        return BrigadierCommand.literalArgumentBuilder("start")
            .requires { s -> s.hasAnyPermission(Permission.ADMIN) }
            .then(
                BrigadierCommand.requiredArgumentBuilder("map", StringArgumentType.string())
                    .executes {
                        if (!plugin.isIdle()) {
                            val message = Component.translatable("team.join.error.not_idle").color(NamedTextColor.RED)
                            it.source.sendMessage(message)
                            return@executes 0
                        }

                        val mapId = StringArgumentType.getString(it, "map")
                        plugin.startGame(MapId(mapId))
                        Command.SINGLE_SUCCESS
                    }
            )
    }
}
