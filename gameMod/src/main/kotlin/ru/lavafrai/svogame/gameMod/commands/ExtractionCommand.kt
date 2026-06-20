package ru.lavafrai.svogame.gameMod.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.logging.LogUtils
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.arguments.EntityArgument
import net.minecraft.network.chat.Component
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraftforge.registries.RegistryObject
import ru.lavafrai.svogame.gameMod.SvoGameMod
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionAuthoringRuntime
import ru.lavafrai.svogame.gameMod.extraction.authoring.ExtractionPoiType
import ru.lavafrai.svogame.gameMod.extraction.definition.ExtractionMapDefinitionService
import ru.lavafrai.svogame.gameMod.extraction.definition.ExtractionValidationIssue
import ru.lavafrai.svogame.gameMod.extraction.definition.ExtractionValidationSeverity
import ru.lavafrai.svogame.gameMod.extraction.kit.ExtractionKitService
import ru.lavafrai.svogame.gameMod.extraction.loot.ExtractionLootService
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.gameMod.server.GameController
import kotlinx.datetime.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.CompletableFuture

object ExtractionCommand {
    private val logger = LogUtils.getLogger()

    fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal("svoex")
                .requires { source -> source.hasPermission(2) }
                .then(
                    Commands.literal("state")
                        .executes { context -> showState(context) }
                )
                .then(
                    Commands.literal("local")
                        .then(
                            Commands.literal("edit")
                                .executes { context -> startLocalEdit(context, LOCAL_DEFAULT_MAP_ID) }
                                .then(
                                    Commands.argument("mapId", StringArgumentType.word())
                                        .executes { context -> startLocalEdit(context, StringArgumentType.getString(context, "mapId")) }
                                )
                        )
                        .then(
                            Commands.literal("start")
                                .executes { context -> startLocalMatch(context, LOCAL_DEFAULT_MAP_ID) }
                                .then(
                                    Commands.argument("mapId", StringArgumentType.word())
                                        .executes { context -> startLocalMatch(context, StringArgumentType.getString(context, "mapId")) }
                                )
                        )
                        .then(
                            Commands.literal("map")
                                .executes { context -> giveLocalMap(context) }
                        )
                        .then(
                            Commands.literal("stop")
                                .executes { context -> stopLocalSession(context) }
                        )
                )
                .then(
                    Commands.literal("edit")
                        .then(
                            Commands.literal("status")
                                .executes { context -> showEditStatus(context) }
                        )
                        .then(
                            Commands.literal("guide")
                                .executes { context -> showEditGuide(context) }
                        )
                )
                .then(
                    Commands.literal("match")
                        .then(
                            Commands.literal("state")
                                .executes { context -> showMatchState(context) }
                        )
                        .then(
                            Commands.literal("squads")
                                .executes { context -> showMatchSquads(context) }
                        )
                        .then(
                            Commands.literal("score")
                                .executes { context -> showMatchScore(context) }
                        )
                        .then(
                            Commands.literal("force-finish")
                                .executes { context -> forceFinish(context) }
                        )
                )
                .then(
                    Commands.literal("wand")
                        .executes { context -> giveWand(context, ExtractionPoiType.LOOT_CONTAINER.id, "common_t1") }
                        .then(
                            Commands.argument("type", StringArgumentType.word())
                                .suggests { _, builder -> suggestAll(wandTypeIds(), builder) }
                                .executes { context ->
                                    giveWand(context, StringArgumentType.getString(context, "type"), null)
                                }
                                .then(
                                    Commands.argument("preset", StringArgumentType.word())
                                        .suggests { context, builder ->
                                            suggestAll(wandPresetIds(StringArgumentType.getString(context, "type")), builder)
                                        }
                                        .executes { context ->
                                            giveWand(
                                                context,
                                                StringArgumentType.getString(context, "type"),
                                                StringArgumentType.getString(context, "preset"),
                                            )
                                        }
                                )
                        )
                )
                .then(
                    Commands.literal("preview")
                        .then(Commands.literal("on").executes { context -> setPreview(context, true) })
                        .then(Commands.literal("off").executes { context -> setPreview(context, false) })
                )
                .then(
                    Commands.literal("validate")
                        .executes { context -> validateAuthoring(context, fix = false) }
                )
                .then(
                    Commands.literal("fix-ids")
                        .executes { context -> validateAuthoring(context, fix = true) }
                )
                .then(
                    Commands.literal("export")
                        .executes { context -> exportDefinition(context) }
                )
                .then(
                    Commands.literal("repair-from-definition")
                        .executes { context -> repairFromDefinition(context) }
                )
                .then(
                    Commands.literal("kit")
                        .then(
                            Commands.literal("list")
                                .executes { context -> listKits(context) }
                        )
                        .then(
                            Commands.literal("reload")
                                .executes { context -> reloadKits(context) }
                        )
                        .then(
                            Commands.literal("load")
                                .then(
                                    Commands.argument("kitId", StringArgumentType.word())
                                        .suggests { _, builder -> suggestAll(ExtractionKitService.kitIds().sorted(), builder) }
                                        .executes { context -> loadKit(context, StringArgumentType.getString(context, "kitId"), null) }
                                        .then(
                                            Commands.argument("player", EntityArgument.player())
                                                .executes { context ->
                                                    loadKit(
                                                        context,
                                                        StringArgumentType.getString(context, "kitId"),
                                                        EntityArgument.getPlayer(context, "player"),
                                                    )
                                                }
                                        )
                                )
                        )
                        .then(
                            Commands.literal("export")
                                .then(
                                    Commands.argument("kitId", StringArgumentType.word())
                                        .suggests { _, builder -> suggestAll(ExtractionKitService.kitIds().sorted(), builder) }
                                        .executes { context -> exportKit(context, StringArgumentType.getString(context, "kitId")) }
                                )
                        )
                )
                .then(
                    Commands.literal("loot")
                        .then(
                            Commands.literal("list")
                                .executes { context -> listLoot(context) }
                        )
                        .then(
                            Commands.literal("simulate")
                                .then(
                                    Commands.argument("tableId", StringArgumentType.word())
                                        .suggests { _, builder -> suggestAll(ExtractionLootService.loadLootTables().keys, builder) }
                                        .then(
                                            Commands.argument("runs", IntegerArgumentType.integer(1, 10000))
                                                .executes { context ->
                                                    simulateLoot(
                                                        context,
                                                        StringArgumentType.getString(context, "tableId"),
                                                        IntegerArgumentType.getInteger(context, "runs"),
                                                    )
                                                }
                                        )
                                )
                        )
                )
                .then(
                    Commands.literal("test")
                        .then(
                            Commands.literal("open-container")
                                .then(
                                    Commands.argument("poiId", StringArgumentType.word())
                                        .suggests { _, builder -> suggestAll(loadedLootContainerIds(), builder) }
                                        .executes { context ->
                                            testOpenContainer(context, StringArgumentType.getString(context, "poiId"))
                                        }
                                )
                        )
                        .then(
                            Commands.literal("reset-runtime")
                                .executes { context -> testResetRuntime(context) }
                        )
                )
        )
        dispatcher.register(
            Commands.literal("svoexspectate")
                .then(
                    Commands.literal("next")
                        .executes { context -> switchSpectatorTarget(context, 1) }
                )
                .then(
                    Commands.literal("prev")
                        .executes { context -> switchSpectatorTarget(context, -1) }
                )
        )
    }

    private fun switchSpectatorTarget(context: CommandContext<CommandSourceStack>, direction: Int): Int {
        val player = runCatching { context.source.playerOrException }.getOrNull() ?: return 0
        val controller = GameController.getInstance() ?: return 0
        return if (controller.switchExtractionSpectatorTarget(player, direction)) 1 else 0
    }

    private fun startLocalEdit(context: CommandContext<CommandSourceStack>, mapId: String): Int {
        val source = context.source
        val player = source.player ?: run {
            source.sendFailure(Component.literal("[SVOEX] /svoex local edit must be run by a player"))
            return 0
        }
        val controller = GameController.getInstance() ?: run {
            source.sendFailure(Component.literal("[SVOEX] GameController is not initialized"))
            return 0
        }
        return controller.startLocalExtractionEdit(player, mapId).fold(
            onSuccess = {
                source.sendSuccess({
                    Component.literal("[SVOEX] Local edit is ready for '$mapId'. Use /svoex wand, place POI, then /svoex local start $mapId")
                }, false)
                1
            },
            onFailure = { error ->
                source.sendFailure(Component.literal("[SVOEX] Local edit failed: ${error.message}"))
                0
            },
        )
    }

    private fun startLocalMatch(context: CommandContext<CommandSourceStack>, mapId: String): Int {
        val source = context.source
        val player = source.player ?: run {
            source.sendFailure(Component.literal("[SVOEX] /svoex local start must be run by a player"))
            return 0
        }
        val controller = GameController.getInstance() ?: run {
            source.sendFailure(Component.literal("[SVOEX] GameController is not initialized"))
            return 0
        }
        return controller.startLocalExtractionMatch(player, mapId).fold(
            onSuccess = {
                source.sendSuccess({
                    Component.literal("[SVOEX] Local match started. Use /svoex local map to inspect all POI; /svoex wand remains available during the match.")
                }, true)
                1
            },
            onFailure = { error ->
                source.sendFailure(Component.literal("[SVOEX] Local match failed: ${error.message}"))
                0
            },
        )
    }

    private fun giveLocalMap(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val player = source.player ?: run {
            source.sendFailure(Component.literal("[SVOEX] /svoex local map must be run by a player"))
            return 0
        }
        val controller = GameController.getInstance() ?: run {
            source.sendFailure(Component.literal("[SVOEX] GameController is not initialized"))
            return 0
        }
        return controller.giveLocalOperationMap(player).fold(
            onSuccess = { count ->
                source.sendSuccess({ Component.literal("[SVOEX] Operation map updated with $count POI. Hover it in the inventory to inspect markers.") }, false)
                1
            },
            onFailure = { error ->
                source.sendFailure(Component.literal("[SVOEX] Could not create local map: ${error.message}"))
                0
            },
        )
    }

    private fun stopLocalSession(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val controller = GameController.getInstance() ?: run {
            source.sendFailure(Component.literal("[SVOEX] GameController is not initialized"))
            return 0
        }
        return controller.stopLocalExtractionSession().fold(
            onSuccess = {
                source.sendSuccess({ Component.literal("[SVOEX] Local SVOEX session stopped.") }, true)
                1
            },
            onFailure = { error ->
                source.sendFailure(Component.literal("[SVOEX] Could not stop local session: ${error.message}"))
                0
            },
        )
    }

    private fun showState(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val controller = GameController.getInstance()
        if (controller == null || !controller.isStateInitialized()) {
            source.sendFailure(Component.literal("[SVOEX] GameController is not initialized"))
            return 0
        }

        when (val state = controller.state) {
            is GameServerState.Idle -> {
                sendStateLine(source, "state=Idle activeMode=none")
                sendStateLine(source, "config testMode=${controllerConfigTestMode()} kits=${ExtractionKitService.kitIds().sorted().joinToString()}")
            }
            is GameServerState.AwaitingWipe -> {
                sendStateLine(source, "state=AwaitingWipe mode=${state.modeId.value} map=${state.map.id} purpose=${state.purpose}")
                sendStateLine(source, "hint=waiting_for_startup_wipe_response")
            }
            is GameServerState.EditingMap -> {
                val pois = ExtractionAuthoringRuntime.loadedPois()
                val counts = pois.groupingBy { it.poiType }.eachCount()
                val mapInfo = ExtractionMapDefinitionService.loadMapInfoFromDisk()
                val bounds = (mapInfo as? MapInfoResult.Success)?.bounds
                sendStateLine(source, "state=EditingMap mode=${state.modeId.value} map=${state.map.id} editSessionId=${state.editSessionId}")
                sendStateLine(source, "authoring loadedPois=${pois.size} counts=$counts")
                sendStateLine(source, "mapinfo=${if (mapInfo is MapInfoResult.Success) "ok" else "error"} bounds=${bounds ?: "-"}")
                sendStateLine(source, "next=/svoex validate -> /svoex export -> /svoex repair-from-definition -> /svo edit-stop")
            }
            is GameServerState.InGame -> {
                val extraction = state.extractionState
                if (extraction == null) {
                    sendStateLine(source, "state=InGame mode=${state.game.modeId.value} phase=${state.phase} map=${state.game.mapInfo.mapId}")
                    sendStateLine(source, "timers prepEnd=${formatInstant(state.game.expectedPreparationsEnd.toEpochMilliseconds())} gameEnd=${formatInstant(state.game.expectedEnd.toEpochMilliseconds())} gameRemaining=${formatDuration(state.game.expectedEnd.toEpochMilliseconds() - nowMillis())}")
                    return 1
                }

                val definition = extraction.mapDefinition
                val poiCounts = definition?.pois?.groupingBy { it.type }?.eachCount() ?: emptyMap()
                val statusCounts = extraction.playerStatuses.values.groupingBy { it }.eachCount()
                val cardCounts = extraction.deathCards.values.groupingBy { it.status }.eachCount()
                val onlinePlayers = state.game.players.count { playerId -> source.server.playerList.getPlayer(playerId.uuid) != null }
                val phaseRemaining = extraction.phaseEndsAtEpochMillis - nowMillis()
                val gameRemaining = state.game.expectedEnd.toEpochMilliseconds() - nowMillis()
                sendStateLine(
                    source,
                    "state=InGame mode=extraction phase=${extraction.phase} mcPhase=${state.phase} map=${state.game.mapInfo.mapId} match=${state.game.gameId}",
                )
                sendStateLine(
                    source,
                    "timers phaseEnds=${formatInstant(extraction.phaseEndsAtEpochMillis)} phaseRemaining=${formatDuration(phaseRemaining)} matchEnd=${formatInstant(state.game.expectedEnd.toEpochMilliseconds())} matchRemaining=${formatDuration(gameRemaining)}",
                )
                sendStateLine(
                    source,
                    "runtime players=${state.game.players.size} online=$onlinePlayers squads=${extraction.roster.sides.size} spectators=${extraction.roster.spectators.size} seed=${extraction.matchSeed}",
                )
                sendStateLine(
                    source,
                    "statuses=$statusCounts issuedKits=${extraction.issuedStartKits.size}/${state.game.players.size} score=${extraction.score}",
                )
                sendStateLine(
                    source,
                    "definition=${definition?.mapId ?: "-"} pois=${definition?.pois?.size ?: 0} poiCounts=$poiCounts bounds=${definition?.bounds ?: "-"}",
                )
                sendStateLine(
                    source,
                    "intel knownSquads=${extraction.squadKnowledge.size} knownPoiTotal=${extraction.squadKnowledge.values.sumOf { it.size }}",
                )
                sendStateLine(
                    source,
                    "cards total=${extraction.deathCards.size} byStatus=$cardCounts activeCarriers=${extraction.deathCards.values.count { it.carrierUuid != null }}",
                )
                sendStateLine(
                    source,
                    "evac expected=${extraction.expectedExtractionZones.joinToString().ifBlank { "-" }} active=${extraction.activeExtractionZones.joinToString().ifBlank { "-" }} evacuated=${extraction.evacuatedPlayers.size}",
                )
                sendStateLine(
                    source,
                    "kits start=${controllerExtractionStartKit()} revive=${controllerExtractionReviveKit()} path=${controllerExtractionKitsPath()}",
                )
            }
        }
        return 1
    }

    private fun sendStateLine(source: CommandSourceStack, text: String) {
        source.sendSuccess({ Component.literal("[SVOEX] $text") }, false)
    }

    private fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()

    private fun formatDuration(millis: Long): String {
        if (millis <= 0L) return "0s"
        val totalSeconds = millis / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            hours > 0 -> "${hours}h${minutes}m${seconds}s"
            minutes > 0 -> "${minutes}m${seconds}s"
            else -> "${seconds}s"
        }
    }

    private fun formatInstant(epochMillis: Long): String {
        if (epochMillis <= 0L) return "-"
        return Instant.ofEpochMilli(epochMillis)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("HH:mm:ss"))
    }

    private fun controllerConfigTestMode(): Boolean {
        return runCatching {
            org.koin.core.context.GlobalContext.get().get<ru.lavafrai.svogame.gameMod.config.ServerConfig>().testMode
        }.getOrDefault(false)
    }

    private fun controllerExtractionStartKit(): String {
        return runCatching {
            org.koin.core.context.GlobalContext.get().get<ru.lavafrai.svogame.gameMod.config.ServerConfig>().extraction.startKitId
        }.getOrDefault("extraction_start")
    }

    private fun controllerExtractionReviveKit(): String {
        return runCatching {
            org.koin.core.context.GlobalContext.get().get<ru.lavafrai.svogame.gameMod.config.ServerConfig>().extraction.reviveKitId
        }.getOrDefault("extraction_revive")
    }

    private fun controllerExtractionKitsPath(): String {
        return runCatching {
            org.koin.core.context.GlobalContext.get().get<ru.lavafrai.svogame.gameMod.config.ServerConfig>().extraction.kitsPath
        }.getOrDefault("config/svoex/extraction/kits")
    }

    private fun showEditStatus(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val editing = currentEditingState(source) ?: return 0
        val pois = ExtractionAuthoringRuntime.loadedPois()
        val mapInfo = ExtractionMapDefinitionService.loadMapInfoFromDisk()
        val mapInfoText = if (mapInfo is MapInfoResult.Success) {
            "mapinfo=ok bounds=${mapInfo.bounds}"
        } else {
            "mapinfo=error"
        }
        val counts = pois.groupingBy { it.poiType }.eachCount()
        source.sendSuccess({
            Component.literal("[SVOEX] edit map=${editing.map.id} mode=${editing.modeId.value} session=${editing.editSessionId}")
        }, false)
        source.sendSuccess({
            Component.literal("[SVOEX] edit loadedPois=${pois.size} counts=$counts $mapInfoText")
        }, false)
        source.sendSuccess({
            Component.literal("[SVOEX] next: /svoex validate -> /svoex export -> /svoex repair-from-definition")
        }, false)
        return 1
    }

    private fun showEditGuide(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        currentEditingState(source) ?: return 0
        listOf(
            "[SVOEX] 1. /svoex wand loot_container common_t1",
            "[SVOEX] 2. /svoex wand revive_beacon",
            "[SVOEX] 3. /svoex wand bounty_terminal",
            "[SVOEX] 4. /svoex wand squad_spawn_marker",
            "[SVOEX] 5. /svoex wand extraction_zone_marker",
            "[SVOEX] 6. /svoex preview on",
            "[SVOEX] 7. /svoex validate",
            "[SVOEX] 8. /svoex export",
            "[SVOEX] 9. /svo edit-stop",
        ).forEach { line ->
            source.sendSuccess({ Component.literal(line) }, false)
        }
        return 1
    }

    private fun showMatchState(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val state = currentExtractionState(source) ?: return 0
        val roster = state.extractionState?.roster
        if (roster == null) {
            source.sendFailure(Component.literal("[SVOEX] Extraction state is missing roster"))
            return 0
        }

        source.sendSuccess({
            Component.literal("[SVOEX] match=${state.game.gameId} phase=${state.extractionState.phase} squads=${roster.sides.size} players=${state.game.players.size} statuses=${state.extractionState.playerStatuses.values.groupingBy { it }.eachCount()}")
        }, false)
        return 1
    }

    private fun showMatchSquads(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val state = currentExtractionState(source) ?: return 0
        val extraction = state.extractionState
        val roster = extraction?.roster
        if (extraction == null || roster == null) {
            source.sendFailure(Component.literal("[SVOEX] Extraction state is missing roster"))
            return 0
        }

        roster.sides.forEach { side ->
            source.sendSuccess({
                val squadId = side.squadId ?: side.id
                val players = side.players.joinToString { player ->
                    val status = extraction.playerStatuses[player.uuid.toString()] ?: "unknown"
                    "${player.uuid}:$status"
                }
                Component.literal("[SVOEX] squad=$squadId display=${side.displayName} players=[$players]")
            }, false)
        }
        if (roster.spectators.isNotEmpty()) {
            source.sendSuccess({
                Component.literal("[SVOEX] spectators=${roster.spectators.joinToString { it.uuid.toString() }}")
            }, false)
        }
        return 1
    }

    private fun showMatchScore(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val state = currentExtractionState(source) ?: return 0
        val score = state.extractionState?.score ?: emptyMap()
        if (score.isEmpty()) {
            source.sendSuccess({ Component.literal("[SVOEX] score=<empty>") }, false)
            return 1
        }
        score.entries.sortedBy { it.key }.forEach { (squadId, value) ->
            source.sendSuccess({ Component.literal("[SVOEX] score squad=$squadId value=$value") }, false)
        }
        return 1
    }

    private fun forceFinish(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val controller = GameController.getInstance()
        val state = currentExtractionState(source) ?: return 0
        controller?.finishGame(null)
        logger.info("[SVOEX] Match force-finish requested by=${source.textName}")
        source.sendSuccess({
            Component.literal("[SVOEX] force-finish requested match=${state.game.gameId}")
        }, true)
        return 1
    }

    private fun giveWand(context: CommandContext<CommandSourceStack>, typeId: String, presetArg: String?): Int {
        val source = context.source
        currentAuthoringMapId(source) ?: return 0
        val player = source.player ?: run {
            source.sendFailure(Component.literal("[SVOEX] Wand must be given to a player"))
            return 0
        }

        val item = wandItem(typeId) ?: run {
            source.sendFailure(Component.literal("[SVOEX] Unknown wand type '$typeId'"))
            return 0
        }
        val stack = ItemStack(item.get())
        val tag = stack.orCreateTag
        tag.putString("svoexWandType", typeId)
        val preset = presetArg ?: ExtractionPoiType.fromId(typeId)?.defaultPreset
        if (preset != null) tag.putString("svoexPreset", preset)
        stack.setHoverName(Component.literal("SVOEX ${typeId}${preset?.let { " [$it]" } ?: ""}"))
        player.inventory.add(stack)
        source.sendSuccess({ Component.literal("[SVOEX] Wand item given: $typeId preset=${preset ?: "-"}") }, false)
        return 1
    }

    private fun setPreview(context: CommandContext<CommandSourceStack>, enabled: Boolean): Int {
        val source = context.source
        currentAuthoringMapId(source) ?: return 0
        val player = source.player ?: run {
            source.sendFailure(Component.literal("[SVOEX] Preview is player-only"))
            return 0
        }
        ExtractionAuthoringRuntime.setPreview(player.uuid, enabled)
        source.sendSuccess({
            Component.literal("[SVOEX] Preview ${if (enabled) "enabled" else "disabled"}")
        }, false)
        return 1
    }

    private fun validateAuthoring(context: CommandContext<CommandSourceStack>, fix: Boolean): Int {
        val source = context.source
        currentAuthoringMapId(source) ?: return 0
        val pois = ExtractionAuthoringRuntime.loadedPois()
        val byId = pois.groupBy { it.poiId }

        byId.filter { it.value.size > 1 }.forEach { (poiId, duplicates) ->
            logger.warn("[SVOEX] Duplicate POI id detected poiId=$poiId count=${duplicates.size}")
            if (fix) {
                duplicates.drop(1).forEach { duplicate ->
                    val old = duplicate.poiId
                    duplicate.regenerateId()
                    logger.info("[SVOEX] POI updated poiId=${duplicate.poiId} changes=regenerated_duplicate_id old=$old")
                }
            }
        }

        val snapshots = ExtractionMapDefinitionService.snapshotLoadedPois()
        val mapInfo = ExtractionMapDefinitionService.loadMapInfoFromDisk() as? MapInfoResult.Success
        val report = ExtractionMapDefinitionService.validateSnapshots(mapInfo, snapshots)
        report.issues.forEach { issue ->
            logValidationIssue(issue)
            sendValidationIssue(source, issue)
        }

        val message = "[SVOEX] Validation finished pois=${snapshots.size} errors=${report.errors} warnings=${report.warnings} fixed=${fix}"
        source.sendSuccess({ Component.literal(message) }, false)
        logger.info(message)
        return if (report.errors == 0 || fix) 1 else 0
    }

    private fun exportDefinition(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val mapId = currentAuthoringMapId(source) ?: return 0
        val mapInfo = ExtractionMapDefinitionService.loadMapInfoFromDisk()
        if (mapInfo !is MapInfoResult.Success) {
            val message = (mapInfo as? MapInfoResult.Error)?.errorMessage ?: "Unknown mapinfo error"
            source.sendFailure(Component.literal("[SVOEX] Export failed: $message"))
            logger.warn("[SVOEX] Export failed mapId=$mapId reason=$message")
            return 0
        }

        val snapshots = ExtractionMapDefinitionService.snapshotLoadedPois()
        logger.info("[SVOEX] Export started mapId=$mapId")
        logger.info("[SVOEX] Export scanned blockEntities=${snapshots.size}")
        source.sendSuccess({
            Component.literal("[SVOEX] Export started mapId=$mapId scanned=${snapshots.size}")
        }, false)

        val server = source.server
        Thread({
            try {
                val definition = ExtractionMapDefinitionService.buildDefinition(mapId, mapInfo, snapshots)
                val report = ExtractionMapDefinitionService.validateDefinition(definition)
                report.issues.forEach { logValidationIssue(it) }
                val file = ExtractionMapDefinitionService.exportDefinition(definition)
                val counts = definition.pois.groupingBy { it.type }.eachCount()
                logger.info(
                    "[SVOEX] Export finished containers=${counts[ExtractionPoiType.LOOT_CONTAINER.id] ?: 0} " +
                        "revive=${counts[ExtractionPoiType.REVIVE_BEACON.id] ?: 0} " +
                        "bounty=${counts[ExtractionPoiType.BOUNTY_TERMINAL.id] ?: 0} " +
                        "spawn=${counts[ExtractionMapDefinitionService.RUNTIME_SQUAD_SPAWN] ?: 0} " +
                        "extractionZones=${counts[ExtractionMapDefinitionService.RUNTIME_EXTRACTION_ZONE] ?: 0}"
                )
                server.execute {
                    report.issues.forEach { sendValidationIssue(source, it) }
                    source.sendSuccess({
                        Component.literal("[SVOEX] Export finished path=${file.path} errors=${report.errors} warnings=${report.warnings}")
                    }, false)
                }
            } catch (e: Exception) {
                logger.error("[SVOEX] Export failed mapId=$mapId", e)
                server.execute {
                    source.sendFailure(Component.literal("[SVOEX] Export failed: ${e.message}"))
                }
            }
        }, "svoex-map-export-$mapId").start()

        return 1
    }

    private fun repairFromDefinition(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val controller = GameController.getInstance()
        if (controller == null || !controller.isStateInitialized()) {
            source.sendFailure(Component.literal("[SVOEX] GameController is not initialized"))
            return 0
        }
        val mapId = when (val state = controller.state) {
            is GameServerState.EditingMap -> state.map.id
            is GameServerState.InGame -> state.game.matchBootSpec?.mapId?.id ?: state.game.mapInfo.mapId
            else -> null
        }
        if (mapId == null) {
            source.sendFailure(Component.literal("[SVOEX] repair-from-definition requires edit mode or active extraction match"))
            return 0
        }
        val repaired = controller.repairExtractionPoisFromDefinition(mapId)
        if (!repaired) {
            source.sendFailure(Component.literal("[SVOEX] Repair failed: generated definition not found for map=$mapId"))
            return 0
        }
        source.sendSuccess({ Component.literal("[SVOEX] Repair from definition requested map=$mapId") }, true)
        logger.info("[SVOEX] Repair from definition requested by=${source.textName} mapId=$mapId")
        return 1
    }

    private fun listKits(context: CommandContext<CommandSourceStack>): Int {
        val kits = ExtractionKitService.kitIds().sorted()
        context.source.sendSuccess({
            Component.literal("[SVOEX] Kits loaded count=${kits.size}: ${kits.joinToString()}")
        }, false)
        return 1
    }

    private fun reloadKits(context: CommandContext<CommandSourceStack>): Int {
        ExtractionKitService.reload()
        val kits = ExtractionKitService.kitIds().sorted()
        context.source.sendSuccess({
            Component.literal("[SVOEX] Kits reloaded count=${kits.size}: ${kits.joinToString()}")
        }, true)
        logger.info("[SVOEX] Kit reload requested by=${context.source.textName} count=${kits.size}")
        return 1
    }

    private fun loadKit(
        context: CommandContext<CommandSourceStack>,
        kitId: String,
        targetArg: net.minecraft.server.level.ServerPlayer?,
    ): Int {
        val target = targetArg ?: context.source.player ?: run {
            context.source.sendFailure(Component.literal("[SVOEX] /svoex kit load is player-only unless target is provided"))
            return 0
        }
        val applied = ExtractionKitService.applyKit(target, kitId, clearInventory = true)
        if (!applied) {
            context.source.sendFailure(Component.literal("[SVOEX] Kit not found: $kitId"))
            return 0
        }
        context.source.sendSuccess({
            Component.literal("[SVOEX] Kit loaded kitId=$kitId player=${target.scoreboardName}")
        }, true)
        return 1
    }

    private fun exportKit(context: CommandContext<CommandSourceStack>, kitId: String): Int {
        val player = context.source.player ?: run {
            context.source.sendFailure(Component.literal("[SVOEX] /svoex kit export is player-only"))
            return 0
        }
        return try {
            val path = ExtractionKitService.exportFromPlayer(player, kitId)
            context.source.sendSuccess({
                Component.literal("[SVOEX] Kit exported kitId=$kitId path=$path")
            }, true)
            1
        } catch (error: Exception) {
            context.source.sendFailure(Component.literal("[SVOEX] Kit export failed: ${error.message}"))
            0
        }
    }

    private fun logValidationIssue(issue: ExtractionValidationIssue) {
        val text = "[SVOEX] Validation issue severity=${issue.severity} code=${issue.code} poiId=${issue.poiId ?: "-"} message=${issue.message}"
        if (issue.severity == ExtractionValidationSeverity.ERROR) {
            logger.warn(text)
        } else {
            logger.info(text)
        }
    }

    private fun sendValidationIssue(source: CommandSourceStack, issue: ExtractionValidationIssue) {
        val text = "[SVOEX] ${issue.severity} ${issue.code}: ${issue.message}${issue.poiId?.let { " poiId=$it" } ?: ""}"
        if (issue.severity == ExtractionValidationSeverity.ERROR) {
            source.sendFailure(Component.literal(text))
        } else {
            source.sendSuccess({ Component.literal(text) }, false)
        }
    }

    private fun listLoot(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val presets = ExtractionLootService.loadPresets()
        val tables = ExtractionLootService.loadLootTables()
        source.sendSuccess({
            Component.literal("[SVOEX] Container presets loaded count=${presets.size}: ${presets.keys.sorted().joinToString()}")
        }, false)
        source.sendSuccess({
            Component.literal("[SVOEX] Loot tables loaded count=${tables.size}: ${tables.keys.sorted().joinToString()}")
        }, false)
        logger.info("[SVOEX] DEV loot list requested presets=${presets.size} tables=${tables.size}")
        return 1
    }

    private fun simulateLoot(
        context: CommandContext<CommandSourceStack>,
        tableId: String,
        runs: Int,
    ): Int {
        val source = context.source
        val totals = ExtractionLootService.simulate(tableId, runs)
        if (totals.isEmpty()) {
            source.sendFailure(Component.literal("[SVOEX] Unknown or empty loot table '$tableId'"))
            return 0
        }
        source.sendSuccess({
            Component.literal("[SVOEX] Loot simulation table=$tableId runs=$runs")
        }, false)
        totals.entries
            .sortedByDescending { it.value }
            .take(10)
            .forEach { (item, count) ->
                source.sendSuccess({ Component.literal("[SVOEX] $item total=$count avg=${"%.2f".format(count.toDouble() / runs)}") }, false)
            }
        logger.info("[SVOEX] DEV loot simulated tableId=$tableId runs=$runs entries=${totals.size}")
        return 1
    }

    private fun testOpenContainer(context: CommandContext<CommandSourceStack>, poiId: String): Int {
        val source = context.source
        val state = currentExtractionState(source) ?: return 0
        val player = source.player ?: run {
            source.sendFailure(Component.literal("[SVOEX] test open-container is player-only"))
            return 0
        }
        val blockEntity = ExtractionAuthoringRuntime.loadedPois()
            .firstOrNull { it.poiId == poiId && it.poiType == ExtractionPoiType.LOOT_CONTAINER.id }
        if (blockEntity == null) {
            source.sendFailure(Component.literal("[SVOEX] Loot container not loaded poiId=$poiId"))
            return 0
        }
        if (blockEntity.containerDestroyed) {
            source.sendFailure(Component.literal("[SVOEX] Container already destroyed poiId=$poiId"))
            logger.warn("[SVOEX] Container open rejected reason=already_destroyed poiId=$poiId")
            return 0
        }
        val result = ExtractionLootService.generateForContainer(blockEntity, state.extractionState?.matchSeed ?: 0L)
        player.openMenu(blockEntity)
        source.sendSuccess({
            Component.literal("[SVOEX] Container opened poiId=$poiId lootTable=${result.lootTableId ?: "-"} generatedStacks=${result.generatedStacks} generatedNow=${result.generatedNow}")
        }, false)
        logger.info("[SVOEX] DEV container opened poiId=$poiId lootTable=${result.lootTableId ?: "-"} generatedStacks=${result.generatedStacks}")
        return 1
    }

    private fun testResetRuntime(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val containers = ExtractionAuthoringRuntime.loadedPois()
            .filter { it.poiType == ExtractionPoiType.LOOT_CONTAINER.id }
        containers.forEach {
            it.clearContent()
            it.lootGenerated = false
            it.containerDestroyed = false
            it.setChanged()
        }
        ExtractionLootService.reload()
        source.sendSuccess({
            Component.literal("[SVOEX] Test runtime reset containers=${containers.size}")
        }, false)
        logger.info("[SVOEX] DEV test runtime reset containers=${containers.size}")
        return 1
    }

    /** Map authoring is normally restricted to edit mode, with one deliberate exception for local SVOEX matches. */
    private fun currentAuthoringMapId(source: CommandSourceStack): String? {
        val controller = GameController.getInstance()
        if (controller == null || !controller.isStateInitialized()) {
            source.sendFailure(Component.literal("[SVOEX] GameController is not initialized"))
            return null
        }
        return when (val state = controller.state) {
            is GameServerState.EditingMap -> state.map.id
            is GameServerState.InGame -> {
                if (controller.isExtractionActive() && controller.isSingleplayerDevelopment()) {
                    state.game.matchBootSpec?.mapId?.id ?: state.game.mapInfo.mapId
                } else {
                    source.sendFailure(Component.literal("[SVOEX] Runtime POI authoring is available only in local singleplayer SVOEX matches"))
                    null
                }
            }
            else -> {
                source.sendFailure(Component.literal("[SVOEX] Extraction map edit mode is not active"))
                null
            }
        }
    }

    private fun currentEditingState(source: CommandSourceStack): GameServerState.EditingMap? {
        val controller = GameController.getInstance()
        if (controller == null || !controller.isStateInitialized()) {
            source.sendFailure(Component.literal("[SVOEX] GameController is not initialized"))
            return null
        }
        val state = controller.state as? GameServerState.EditingMap
        if (state == null) {
            source.sendFailure(Component.literal("[SVOEX] Extraction map edit mode is not active"))
            return null
        }
        return state
    }

    private fun currentExtractionState(source: CommandSourceStack): GameServerState.InGame? {
        val controller = GameController.getInstance()
        if (controller == null || !controller.isStateInitialized()) {
            source.sendFailure(Component.literal("[SVOEX] GameController is not initialized"))
            return null
        }
        if (!controller.isExtractionActive()) {
            source.sendFailure(Component.literal("[SVOEX] Extraction mode is not active"))
            return null
        }
        val state = controller.state as? GameServerState.InGame
        if (state == null) {
            source.sendFailure(Component.literal("[SVOEX] No active extraction match"))
            return null
        }
        return state
    }

    private fun wandItem(typeId: String): RegistryObject<Item>? {
        return when (typeId) {
            ExtractionPoiType.LOOT_CONTAINER.id -> SvoGameMod.Companion.Items.LOOT_CONTAINER_ITEM
            ExtractionPoiType.REVIVE_BEACON.id -> SvoGameMod.Companion.Items.REVIVE_BEACON_ITEM
            ExtractionPoiType.BOUNTY_TERMINAL.id -> SvoGameMod.Companion.Items.BOUNTY_TERMINAL_ITEM
            ExtractionPoiType.SQUAD_SPAWN_MARKER.id -> SvoGameMod.Companion.Items.SQUAD_SPAWN_MARKER_ITEM
            ExtractionPoiType.EXTRACTION_ZONE_MARKER.id -> SvoGameMod.Companion.Items.EXTRACTION_ZONE_MARKER_ITEM
            SvoGameMod.Companion.Blocks.SvoexIds.REINFORCED_CONCRETE -> SvoGameMod.Companion.Items.REINFORCED_CONCRETE_ITEM
            SvoGameMod.Companion.Blocks.SvoexIds.REINFORCED_METAL -> SvoGameMod.Companion.Items.REINFORCED_METAL_ITEM
            SvoGameMod.Companion.Blocks.SvoexIds.REINFORCED_GLASS -> SvoGameMod.Companion.Items.REINFORCED_GLASS_ITEM
            else -> null
        }
    }

    private fun wandTypeIds(): List<String> {
        return listOf(
            ExtractionPoiType.LOOT_CONTAINER.id,
            ExtractionPoiType.REVIVE_BEACON.id,
            ExtractionPoiType.BOUNTY_TERMINAL.id,
            ExtractionPoiType.SQUAD_SPAWN_MARKER.id,
            ExtractionPoiType.EXTRACTION_ZONE_MARKER.id,
            SvoGameMod.Companion.Blocks.SvoexIds.REINFORCED_CONCRETE,
            SvoGameMod.Companion.Blocks.SvoexIds.REINFORCED_METAL,
            SvoGameMod.Companion.Blocks.SvoexIds.REINFORCED_GLASS,
        )
    }

    private fun wandPresetIds(typeId: String): Collection<String> {
        if (typeId == ExtractionPoiType.LOOT_CONTAINER.id) {
            return ExtractionLootService.loadPresets().keys.sorted()
        }
        return ExtractionPoiType.fromId(typeId)?.defaultPreset?.let { listOf(it) } ?: emptyList()
    }

    private fun loadedLootContainerIds(): List<String> {
        return ExtractionAuthoringRuntime.loadedPois()
            .filter { it.poiType == ExtractionPoiType.LOOT_CONTAINER.id }
            .map { it.poiId }
            .sorted()
    }

    private fun suggestAll(values: Iterable<String>, builder: SuggestionsBuilder): CompletableFuture<Suggestions> {
        val remaining = builder.remainingLowerCase
        values
            .filter { it.lowercase().startsWith(remaining) }
            .forEach { builder.suggest(it) }
        return builder.buildFuture()
    }

    private const val LOCAL_DEFAULT_MAP_ID = "singleplayer"
}
