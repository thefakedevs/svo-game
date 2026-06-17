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
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.velocity.Permission
import ru.lavafrai.svogame.velocity.SvoVelocityPlugin
import ru.lavafrai.svogame.velocity.command.api.Subcommand
import ru.lavafrai.svogame.velocity.command.suggestion.EventMapSuggestionProvider
import ru.lavafrai.svogame.velocity.command.suggestion.EventModeSuggestionProvider
import ru.lavafrai.svogame.velocity.hasAnyPermission

class EditSubcommand : Subcommand {
    override fun getNode(plugin: SvoVelocityPlugin): LiteralArgumentBuilder<CommandSource> {
        val modeSuggestions = EventModeSuggestionProvider(plugin.eventServerCatalog)
        val mapSuggestions = EventMapSuggestionProvider(plugin.eventServerCatalog)
        return BrigadierCommand.literalArgumentBuilder("edit")
            .requires { source -> source.hasAnyPermission(Permission.ADMIN) }
            .then(
                BrigadierCommand.requiredArgumentBuilder("mode", StringArgumentType.string())
                    .suggests(modeSuggestions)
                    .then(
                        BrigadierCommand.requiredArgumentBuilder("map", StringArgumentType.string())
                            .suggests(mapSuggestions)
                            .executes { context ->
                                val modeId = GameModeId(StringArgumentType.getString(context, "mode"))
                                val mapId = MapId(StringArgumentType.getString(context, "map"))
                                executeEdit(plugin, context.source, modeId, mapId)
                            }
                    )
            )
    }

    private fun executeEdit(
        plugin: SvoVelocityPlugin,
        source: CommandSource,
        modeId: GameModeId,
        mapId: MapId,
    ): Int {
        if (!plugin.isIdle()) {
            source.sendMessage(Component.translatable("team.join.error.not_idle").color(NamedTextColor.RED))
            return 0
        }
        if (modeId != GameModeIds.EXTRACTION) {
            source.sendMessage(Component.text("Map edit mode is only available for extraction.", NamedTextColor.RED))
            return 0
        }

        plugin.logger.info("[SVO][extraction] Edit command accepted modeId=${modeId.value} mapId=${mapId.id}")
        source.sendMessage(Component.text("Extraction edit accepted for map ${mapId.id}. Starting restart pipeline.", NamedTextColor.YELLOW))
        source.sendMessage(Component.text("After the event server restarts: /svoex edit status, /svoex edit guide, /svoex wand ...", NamedTextColor.GRAY))
        plugin.startEdit(modeId, mapId, source)
        return Command.SINGLE_SUCCESS
    }
}
