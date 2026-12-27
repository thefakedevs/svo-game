package ru.lavafrai.svogame.gameMod.common.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.DoubleArgumentType
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import ru.lavafrai.svogame.gameMod.common.map.CommonMapGameRules
import ru.lavafrai.svogame.gameMod.common.map.CommonMapRenderer
import ru.lavafrai.svogame.gameMod.common.map.CommonMapServerState
import ru.lavafrai.svogame.gameMod.common.map.CommonMapStorage
import ru.lavafrai.svogame.gameMod.common.map.CommonMapZone
import ru.lavafrai.svogame.gameMod.common.map.MapRenderMode
import ru.lavafrai.svogame.gameMod.shared.api.MapZone

private typealias Context = CommandContext<CommandSourceStack>

object SvoMapCommand {
    fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(Commands.literal("svomap").requires { it.hasPermission(2) }
            .then(renderCommand())
            .then(CommonMapGameRules.settingsCommand())
            .then(zoneCommand())
            .then(BoundsCommand.node())
            .then(Commands.literal("open").executes {
                if (CommonMapServerState.open(it.source.playerOrException, requireHeldItem = false)) 1 else 0
            })
        )
        // Old command blocks keep working even if match orchestration is disabled.
        dispatcher.register(Commands.literal("svoex").requires { it.hasPermission(2) }
            .then(Commands.literal("map").then(renderCommand())))
    }

    private fun renderCommand(): LiteralArgumentBuilder<CommandSourceStack> {
        val root = withBounds(Commands.literal("render"), MapRenderMode.TACTICAL)
        for (mode in MapRenderMode.entries) root.then(withBounds(Commands.literal(mode.commandName), mode))
        return root
    }

    private fun withBounds(node: LiteralArgumentBuilder<CommandSourceStack>, mode: MapRenderMode): LiteralArgumentBuilder<CommandSourceStack> {
        fun coord(name: String) = Commands.argument(name, IntegerArgumentType.integer(-30_000_000, 30_000_000))
        val end = coord("maxZ").executes { render(it, mode, 1) }
            .then(Commands.argument("scale", IntegerArgumentType.integer(1, 8))
                .executes { render(it, mode, IntegerArgumentType.getInteger(it, "scale")) })
        return node.executes { render(it, mode, null) }
            .then(Commands.literal("current").executes { render(it, mode, null, current = true) })
            .then(coord("minX").then(coord("minZ").then(coord("maxX").then(end))))
    }

    private fun render(ctx: Context, mode: MapRenderMode, scale: Int?, current: Boolean = false): Int {
        val source = ctx.source
        fun arg(name: String) = IntegerArgumentType.getInteger(ctx, name)
        return try {
            val bounds = when {
                current -> {
                    val map = requireNotNull(CommonMapStorage.load(source.server)) { "No map rendered in this world" }
                    require(map.dimension == source.level.dimension().location().toString()) {
                        "Switch to the map dimension " + map.dimension
                    }
                    map.bounds
                }
                scale == null -> CommonMapRenderer.defaultRenderBounds()
                else -> CommonMapRenderer.boundsFor(arg("minX"), arg("minZ"), arg("maxX"), arg("maxZ"), scale)
            }
            CommonMapRenderer.render(source.level, bounds, mode) { line ->
                source.sendSuccess({ Component.literal(line) }, false)
            }.whenComplete { result, error ->
                if (error != null) {
                    source.sendFailure(Component.literal("Map render failed: " + (error.cause ?: error).message))
                } else {
                    val b = result.bounds
                    source.sendSuccess({ Component.literal("Common map rendered: " + result.mode.commandName +
                        " " + b.imageWidth + "×" + b.imageHeight + " • " + result.imagePath) }, true)
                }
            }
            1
        } catch (e: Exception) {
            source.sendFailure(Component.literal("Map render failed: " + e.message))
            0
        }
    }

    private fun zoneCommand(): LiteralArgumentBuilder<CommandSourceStack> {
        fun coord(name: String) = Commands.argument(name, DoubleArgumentType.doubleArg(-30_000_000.0, 30_000_000.0))
        fun size(name: String) = Commands.argument(name, DoubleArgumentType.doubleArg(0.01, 60_000_000.0))
        val trigger = coord("triggerX").then(coord("triggerZ").then(
            size("triggerSize").executes { applyZone(it, "set") }
        ))
        val area = coord("areaX").then(coord("areaZ").then(size("areaSize").then(trigger)))
        return Commands.literal("zone")
            .then(Commands.literal("set").then(area))
            .then(Commands.literal("move").then(coord("triggerX").then(coord("triggerZ").executes { applyZone(it, "move") })))
            .then(Commands.literal("demo").executes { applyZone(it, "demo") })
            .then(Commands.literal("clear").executes { applyZone(it, "clear") })
    }

    private fun applyZone(ctx: Context, operation: String): Int {
        val level = ctx.source.level
        fun arg(name: String) = DoubleArgumentType.getDouble(ctx, name)
        try {
            when (operation) {
                "set" -> CommonMapZone.update(level, MapZone(
                    arg("areaX"), arg("areaZ"), arg("areaSize"), arg("triggerX"), arg("triggerZ"), arg("triggerSize")
                ))
                "move" -> {
                    val zone = requireNotNull(CommonMapZone.current(level)) { "Use /svomap zone set first" }
                    CommonMapZone.update(level, zone.copy(triggerX = arg("triggerX"), triggerZ = arg("triggerZ")))
                }
                "clear" -> CommonMapZone.clear(level)
                "demo" -> CommonMapZone.preview(level)
            }
        } catch (e: IllegalArgumentException) {
            ctx.source.sendFailure(Component.literal(e.message ?: "Invalid zone"))
            return 0
        }
        CommonMapServerState.refreshMarkersForAll(level.server, force = true)
        ctx.source.sendSuccess({ Component.literal("SVO map zone • " + operation) }, false)
        return 1
    }
}
