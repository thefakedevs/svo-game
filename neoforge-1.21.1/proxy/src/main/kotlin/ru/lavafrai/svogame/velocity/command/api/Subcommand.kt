package ru.lavafrai.svogame.velocity.command.api

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.velocitypowered.api.command.CommandSource
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin

interface Subcommand {
    fun getNode(plugin: SvoVelocityPlugin): LiteralArgumentBuilder<CommandSource>
}

