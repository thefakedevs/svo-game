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

class EditStopSubcommand : Subcommand {
    override fun getNode(plugin: SvoVelocityPlugin): LiteralArgumentBuilder<CommandSource> {
        return BrigadierCommand.literalArgumentBuilder("edit-stop")
            .requires { source -> source.hasAnyPermission(Permission.ADMIN) }
            .executes { context ->
                if (plugin.stopEdit()) {
                    context.source.sendMessage(Component.text("Extraction edit mode stop requested.", NamedTextColor.GREEN))
                    context.source.sendMessage(Component.text("Check /svo status before starting a match.", NamedTextColor.GRAY))
                    Command.SINGLE_SUCCESS
                } else {
                    context.source.sendMessage(Component.text("Extraction edit mode is not active.", NamedTextColor.RED))
                    0
                }
            }
    }
}
