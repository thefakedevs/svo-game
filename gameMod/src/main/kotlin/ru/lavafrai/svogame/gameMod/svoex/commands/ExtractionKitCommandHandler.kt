package ru.lavafrai.svogame.gameMod.svoex.commands

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.logging.LogUtils
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.arguments.EntityArgument
import net.minecraft.network.chat.Component
import ru.lavafrai.svogame.gameMod.svoex.usecases.SvoexKitAdminUseCase

/** Brigadier adapter for SVOEX kit administration. */
class ExtractionKitCommandHandler(
    private val kits: SvoexKitAdminUseCase = SvoexKitAdminUseCase(),
) {
    private val logger = LogUtils.getLogger()

    fun node(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("kit")
            .then(Commands.literal("list").executes(::list))
            .then(Commands.literal("reload").executes(::reload))
            .then(
                Commands.literal("load")
                    .then(
                        Commands.argument("kitId", StringArgumentType.word())
                            .suggests { _, builder -> suggest(kits.listIds(), builder) }
                            .executes { context -> load(context, StringArgumentType.getString(context, "kitId"), null) }
                            .then(
                                Commands.argument("player", EntityArgument.player())
                                    .executes { context ->
                                        load(
                                            context,
                                            StringArgumentType.getString(context, "kitId"),
                                            EntityArgument.getPlayer(context, "player"),
                                        )
                                    },
                            ),
                    ),
            )
            .then(
                Commands.literal("export")
                    .then(
                        Commands.argument("kitId", StringArgumentType.word())
                            .suggests { _, builder -> suggest(kits.listIds(), builder) }
                            .executes { context -> export(context, StringArgumentType.getString(context, "kitId")) },
                    ),
            )

    private fun list(context: CommandContext<CommandSourceStack>): Int {
        val ids = kits.listIds()
        context.source.sendSuccess({ Component.literal("[SVOEX] Kits loaded count=${ids.size}: ${ids.joinToString()}") }, false)
        return 1
    }

    private fun reload(context: CommandContext<CommandSourceStack>): Int {
        val ids = kits.reload()
        context.source.sendSuccess({ Component.literal("[SVOEX] Kits reloaded count=${ids.size}: ${ids.joinToString()}") }, true)
        logger.info("[SVOEX] Kit reload requested by=${context.source.textName} count=${ids.size}")
        return 1
    }

    private fun load(
        context: CommandContext<CommandSourceStack>,
        kitId: String,
        targetArgument: net.minecraft.server.level.ServerPlayer?,
    ): Int {
        val target = targetArgument ?: context.source.player ?: run {
            context.source.sendFailure(Component.literal("[SVOEX] /svoex kit load is player-only unless target is provided"))
            return 0
        }
        if (!kits.apply(target, kitId)) {
            context.source.sendFailure(Component.literal("[SVOEX] Kit not found: $kitId"))
            return 0
        }
        context.source.sendSuccess({
            Component.literal("[SVOEX] Kit loaded kitId=$kitId player=${target.scoreboardName}")
        }, true)
        return 1
    }

    private fun export(context: CommandContext<CommandSourceStack>, kitId: String): Int {
        val player = context.source.player ?: run {
            context.source.sendFailure(Component.literal("[SVOEX] /svoex kit export is player-only"))
            return 0
        }
        val path = kits.export(player, kitId).getOrElse { error ->
            context.source.sendFailure(Component.literal("[SVOEX] Kit export failed: " + error.message))
            return 0
        }
        context.source.sendSuccess({ Component.literal("[SVOEX] Kit exported kitId=$kitId path=$path") }, true)
        return 1
    }

    private fun suggest(values: Iterable<String>, builder: SuggestionsBuilder) =
        values.sorted().forEach(builder::suggest).let { builder.buildFuture() }
}
