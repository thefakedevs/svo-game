package ru.lavafrai.svogame.gameMod.svoex.commands

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import ru.lavafrai.svogame.gameMod.svoex.api.SvoexGameAccess

/** Brigadier adapter for local SVOEX sessions and spectator target cycling. */
class ExtractionSessionCommandHandler(
    private val controller: SvoexGameAccess,
) {
    fun localNode(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("local")
            .then(
                Commands.literal("edit")
                    .executes { startEdit(it, DEFAULT_MAP_ID) }
                    .then(Commands.argument("mapId", StringArgumentType.word())
                        .executes { context -> startEdit(context, StringArgumentType.getString(context, "mapId")) }),
            )
            .then(
                Commands.literal("start")
                    .executes { startMatch(it, DEFAULT_MAP_ID) }
                    .then(Commands.argument("mapId", StringArgumentType.word())
                        .executes { context -> startMatch(context, StringArgumentType.getString(context, "mapId")) }),
            )
            .then(Commands.literal("map").executes(::giveMap))
            .then(Commands.literal("stop").executes(::stop))

    fun spectateNode(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("svoexspectate")
            .then(Commands.literal("next").executes { switchTarget(it, 1) })
            .then(Commands.literal("prev").executes { switchTarget(it, -1) })

    private fun switchTarget(context: CommandContext<CommandSourceStack>, direction: Int): Int {
        val player = runCatching { context.source.playerOrException }.getOrNull() ?: return 0
        return if (controller.switchExtractionSpectatorTarget(player, direction)) 1 else 0
    }

    private fun startEdit(context: CommandContext<CommandSourceStack>, mapId: String): Int {
        val source = context.source
        val player = source.player ?: return fail(source, "[SVOEX] /svoex local edit must be run by a player")
        return controller.startLocalExtractionEdit(player, mapId).fold(
            onSuccess = {
                source.sendSuccess({ Component.literal("[SVOEX] Local edit is ready for '$mapId'. Use /svoex wand, place POI, then /svoex local start $mapId") }, false)
                1
            },
            onFailure = { error -> fail(source, "[SVOEX] Local edit failed: " + error.message) },
        )
    }

    private fun startMatch(context: CommandContext<CommandSourceStack>, mapId: String): Int {
        val source = context.source
        val player = source.player ?: return fail(source, "[SVOEX] /svoex local start must be run by a player")
        return controller.startLocalExtractionMatch(player, mapId).fold(
            onSuccess = {
                source.sendSuccess({ Component.literal("[SVOEX] Local match started. Use /svoex local map to inspect all POI.") }, true)
                1
            },
            onFailure = { error -> fail(source, "[SVOEX] Local match failed: " + error.message) },
        )
    }

    private fun giveMap(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val player = source.player ?: return fail(source, "[SVOEX] /svoex local map must be run by a player")
        return controller.giveLocalOperationMap(player).fold(
            onSuccess = { count ->
                source.sendSuccess({ Component.literal("[SVOEX] Operation map updated with $count POI.") }, false)
                1
            },
            onFailure = { error -> fail(source, "[SVOEX] Could not create local map: " + error.message) },
        )
    }

    private fun stop(context: CommandContext<CommandSourceStack>): Int =
        controller.stopLocalExtractionSession().fold(
            onSuccess = {
                context.source.sendSuccess({ Component.literal("[SVOEX] Local SVOEX session stopped.") }, true)
                1
            },
            onFailure = { error -> fail(context.source, "[SVOEX] Could not stop local session: " + error.message) },
        )

    private fun fail(source: CommandSourceStack, message: String): Int {
        source.sendFailure(Component.literal(message))
        return 0
    }

    private companion object {
        const val DEFAULT_MAP_ID = "local_extraction"
    }
}
