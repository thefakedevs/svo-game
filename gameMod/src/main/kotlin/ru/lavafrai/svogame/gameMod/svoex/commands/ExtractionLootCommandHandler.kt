package ru.lavafrai.svogame.gameMod.svoex.commands

import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.logging.LogUtils
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.api.SvoexGameAccess
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionAuthoringRuntime
import ru.lavafrai.svogame.gameMod.svoex.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.svoex.loot.ExtractionLootService
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState

/** Brigadier adapter for SVOEX loot diagnostics and local test operations. */
class ExtractionLootCommandHandler(
    private val controller: SvoexGameAccess,
) {
    private val logger = LogUtils.getLogger()

    fun lootNode(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("loot")
            .then(Commands.literal("list").executes(::list))
            .then(
                Commands.literal("simulate")
                    .then(
                        Commands.argument("tableId", StringArgumentType.word())
                            .suggests { _, builder -> suggest(ExtractionLootService.loadLootTables().keys, builder) }
                            .then(
                                Commands.argument("runs", IntegerArgumentType.integer(1, 10000))
                                    .executes { context ->
                                        simulate(context, StringArgumentType.getString(context, "tableId"), IntegerArgumentType.getInteger(context, "runs"))
                                    },
                            ),
                    ),
            )

    fun testNode(): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("test")
            .then(
                Commands.literal("open-container")
                    .then(
                        Commands.argument("poiId", StringArgumentType.word())
                            .suggests { _, builder -> suggest(loadedContainerIds(), builder) }
                            .executes { context -> openContainer(context, StringArgumentType.getString(context, "poiId")) },
                    ),
            )
            .then(Commands.literal("reset-runtime").executes(::resetRuntime))

    private fun list(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val presets = ExtractionLootService.loadPresets()
        val tables = ExtractionLootService.loadLootTables()
        source.sendSuccess({ Component.literal("[SVOEX] Container presets loaded count=${presets.size}: ${presets.keys.sorted().joinToString()}") }, false)
        source.sendSuccess({ Component.literal("[SVOEX] Loot tables loaded count=${tables.size}: ${tables.keys.sorted().joinToString()}") }, false)
        logger.info("[SVOEX] DEV loot list requested presets=${presets.size} tables=${tables.size}")
        return 1
    }

    private fun simulate(context: CommandContext<CommandSourceStack>, tableId: String, runs: Int): Int {
        val totals = ExtractionLootService.simulate(tableId, runs)
        if (totals.isEmpty()) {
            context.source.sendFailure(Component.literal("[SVOEX] Unknown or empty loot table '$tableId'"))
            return 0
        }
        context.source.sendSuccess({ Component.literal("[SVOEX] Loot simulation table=$tableId runs=$runs") }, false)
        totals.entries.sortedByDescending { it.value }.take(10).forEach { (item, count) ->
            context.source.sendSuccess({ Component.literal("[SVOEX] $item total=$count avg=" + "%.2f".format(count.toDouble() / runs)) }, false)
        }
        logger.info("[SVOEX] DEV loot simulated tableId=$tableId runs=$runs entries=${totals.size}")
        return 1
    }

    private fun openContainer(context: CommandContext<CommandSourceStack>, poiId: String): Int {
        val source = context.source
        val state = currentMatch(source) ?: return 0
        val player = source.player ?: run {
            source.sendFailure(Component.literal("[SVOEX] test open-container is player-only"))
            return 0
        }
        val blockEntity = ExtractionAuthoringRuntime.loadedPois()
            .firstOrNull { it.poiId == poiId && it.poiType == ExtractionPoiType.LOOT_CONTAINER.id }
            ?: run {
                source.sendFailure(Component.literal("[SVOEX] Loot container not loaded poiId=$poiId"))
                return 0
            }
        if (blockEntity.containerDestroyed) {
            source.sendFailure(Component.literal("[SVOEX] Container already destroyed poiId=$poiId"))
            return 0
        }
        val result = ExtractionLootService.generateForContainer(blockEntity, state.extractionState?.matchSeed ?: 0L)
        player.openMenu(blockEntity)
        source.sendSuccess({
            Component.literal("[SVOEX] Container opened poiId=$poiId lootTable=${result.lootTableId ?: "-"} generatedStacks=${result.generatedStacks} generatedNow=${result.generatedNow}")
        }, false)
        return 1
    }

    private fun resetRuntime(context: CommandContext<CommandSourceStack>): Int {
        val containers = ExtractionAuthoringRuntime.loadedPois().filter { it.poiType == ExtractionPoiType.LOOT_CONTAINER.id }
        containers.forEach {
            it.clearContent()
            it.lootGenerated = false
            it.containerDestroyed = false
            it.setChanged()
        }
        ExtractionLootService.reload()
        context.source.sendSuccess({ Component.literal("[SVOEX] Test runtime reset containers=${containers.size}") }, false)
        logger.info("[SVOEX] DEV test runtime reset containers=${containers.size}")
        return 1
    }

    private fun currentMatch(source: CommandSourceStack): GameServerState.InGame? {
        val state = controller.state as? GameServerState.InGame
        if (state?.extractionState == null) {
            source.sendFailure(Component.literal("[SVOEX] This command requires an active SVOEX match"))
            return null
        }
        return state
    }

    private fun loadedContainerIds(): List<String> = ExtractionAuthoringRuntime.loadedPois()
        .filter { it.poiType == ExtractionPoiType.LOOT_CONTAINER.id }
        .mapNotNull { it.poiId }
        .sorted()

    private fun suggest(values: Iterable<String>, builder: SuggestionsBuilder) =
        values.sorted().forEach(builder::suggest).let { builder.buildFuture() }
}
