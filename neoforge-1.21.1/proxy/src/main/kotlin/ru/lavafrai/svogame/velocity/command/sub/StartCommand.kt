package ru.lavafrai.svogame.velocity.command.sub

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.velocitypowered.api.command.BrigadierCommand
import com.velocitypowered.api.command.CommandSource
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.velocity.Permission
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.command.api.Subcommand
import ru.lavafrai.svogame.velocity.command.suggestion.EventMapSuggestionProvider
import ru.lavafrai.svogame.velocity.command.suggestion.EventModeSuggestionProvider
import ru.lavafrai.svogame.velocity.hasAnyPermission

class StartSubcommand : Subcommand {
    override fun getNode(plugin: SvoVelocityPlugin): LiteralArgumentBuilder<CommandSource> {
        val modeSuggestions = EventModeSuggestionProvider(plugin.eventServerCatalog)
        val mapSuggestions = EventMapSuggestionProvider(plugin.eventServerCatalog)
        return BrigadierCommand.literalArgumentBuilder("start")
            .requires { s -> s.hasAnyPermission(Permission.ADMIN) }
            .then(
                BrigadierCommand.requiredArgumentBuilder("mode", StringArgumentType.string())
                    .suggests(modeSuggestions)
                    .then(
                        BrigadierCommand.requiredArgumentBuilder("map", StringArgumentType.string())
                            .suggests(mapSuggestions)
                            .executes {
                                val modeId = GameModeId(StringArgumentType.getString(it, "mode"))
                                val mapId = MapId(StringArgumentType.getString(it, "map"))
                                executeStart(plugin, it.source, modeId, mapId)
                            }
                    )
            )
    }

    private fun executeStart(
        plugin: SvoVelocityPlugin,
        source: CommandSource,
        modeId: GameModeId,
        mapId: MapId,
    ): Int {
        if (!plugin.isIdle()) {
            val message = Component.translatable("team.join.error.not_idle").color(NamedTextColor.RED)
            source.sendMessage(message)
            return 0
        }

        return if (plugin.startGame(modeId, mapId, source)) Command.SINGLE_SUCCESS else 0
    }
}
