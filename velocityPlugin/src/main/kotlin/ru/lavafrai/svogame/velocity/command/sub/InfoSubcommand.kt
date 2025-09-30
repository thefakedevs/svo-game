package ru.lavafrai.svogame.velocity.command.sub

import com.mojang.brigadier.Command
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.velocitypowered.api.command.CommandSource
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.command.api.Subcommand

class InfoSubcommand : Subcommand {
    override fun getNode(plugin: SvoVelocityPlugin): LiteralArgumentBuilder<CommandSource> {
        return com.velocitypowered.api.command.BrigadierCommand.literalArgumentBuilder("info")
            .executes {
                it.source.sendMessage(Component.text("SVO info", NamedTextColor.GREEN))
                Command.SINGLE_SUCCESS
            }
    }
}

