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
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlocks
import ru.lavafrai.svogame.gameMod.svoex.loot.ExtractionLootService
import ru.lavafrai.svogame.gameMod.svoex.loot.LootContainerBlockEntity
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
                        Commands.argument("indexedId", StringArgumentType.word())
                            .suggests { _, builder -> suggest(loadedContainerIds(), builder) }
                            .executes { context -> openContainer(context, StringArgumentType.getString(context, "indexedId")) },
                    ),
            )
            .then(Commands.literal("reset-runtime").executes(::resetRuntime))

    private fun list(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val tables = ExtractionLootService.loadLootTables()
        source.sendSuccess({ Component.literal("[SVOEX] Loot tables loaded count=${tables.size}: ${tables.keys.sorted().joinToString()}") }, false)
        logger.info("[SVOEX] DEV loot list requested tables=${tables.size}")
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

    private fun openContainer(context: CommandContext<CommandSourceStack>, indexedId: String): Int {
        val source = context.source
        val state = currentMatch(source) ?: return 0
        val player = source.player ?: run {
            source.sendFailure(Component.literal("[SVOEX] test open-container is player-only"))
            return 0
        }
        val entry = IndexedBlocks.entries(source.server)
            .firstOrNull { it.type == SvoexIndexedBlockType.LOOT_CONTAINER.id && IndexedBlocks.indexedId(it.type, it.dimension, it.pos) == indexedId }
            ?: run {
                source.sendFailure(Component.literal("[SVOEX] Loot container not indexed indexedId=$indexedId"))
                return 0
            }
        val level = source.server.allLevels.firstOrNull { IndexedBlocks.dimensionId(it) == entry.dimension }
            ?: run {
                source.sendFailure(Component.literal("[SVOEX] Loot container dimension not loaded indexedId=$indexedId dimension=${entry.dimension}"))
                return 0
            }
        val blockEntity = level.getBlockEntity(entry.pos) as? LootContainerBlockEntity
            ?: run {
                source.sendFailure(Component.literal("[SVOEX] Loot container block entity missing indexedId=$indexedId"))
                return 0
            }
        if (blockEntity.containerDestroyed) {
            source.sendFailure(Component.literal("[SVOEX] Container already destroyed indexedId=$indexedId"))
            return 0
        }
        val result = ExtractionLootService.generateForContainer(blockEntity, state.extractionState?.matchSeed ?: 0L)
        player.openMenu(blockEntity)
        source.sendSuccess({
            Component.literal("[SVOEX] Container opened indexedId=$indexedId lootTable=${result.lootTableId ?: "-"} generatedStacks=${result.generatedStacks} generatedNow=${result.generatedNow}")
        }, false)
        return 1
    }

    private fun resetRuntime(context: CommandContext<CommandSourceStack>): Int {
        val containers = IndexedBlocks.entries(context.source.server)
            .filter { it.type == SvoexIndexedBlockType.LOOT_CONTAINER.id }
            .mapNotNull { entry ->
                val level = context.source.server.allLevels.firstOrNull { IndexedBlocks.dimensionId(it) == entry.dimension }
                level?.getBlockEntity(entry.pos) as? LootContainerBlockEntity
            }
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

    private fun loadedContainerIds(): List<String> =
        IndexedBlocks.entries(controller.server)
            .filter { it.type == SvoexIndexedBlockType.LOOT_CONTAINER.id }
            .map { IndexedBlocks.indexedId(it.type, it.dimension, it.pos) }

    private fun suggest(values: Iterable<String>, builder: SuggestionsBuilder) =
        values.sorted().forEach(builder::suggest).let { builder.buildFuture() }
}
