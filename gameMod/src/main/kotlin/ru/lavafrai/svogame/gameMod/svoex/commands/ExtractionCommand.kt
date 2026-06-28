package ru.lavafrai.svogame.gameMod.svoex.commands

import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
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
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionDeathCardStatus
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlockPreviewRuntime
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionMapDefinitionService
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionValidationIssue
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionValidationSeverity
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockDefinitions
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlocks
import ru.lavafrai.svogame.gameMod.svoex.kit.ExtractionKitService
import ru.lavafrai.svogame.gameMod.svoex.loot.ExtractionLootService
import ru.lavafrai.svogame.gameMod.svoex.loot.LootContainerBlockEntity
import ru.lavafrai.svogame.gameMod.svoex.usecases.SvoexKitAdminUseCase
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.gameMod.svoex.api.SvoexGameAccess
import kotlinx.datetime.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.CompletableFuture

class ExtractionCommand(
    private val controller: SvoexGameAccess,
    private val config: ServerConfig,
) {
    private val logger = LogUtils.getLogger()
    private val kitAdmin = SvoexKitAdminUseCase()
    private val kitCommands = ExtractionKitCommandHandler(kitAdmin)
    private val lootCommands = ExtractionLootCommandHandler(controller)
    private val sessionCommands = ExtractionSessionCommandHandler(controller)
    private val matchCommands = ExtractionMatchCommandHandler(controller)

    fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal("svoex")
                .requires { source -> source.hasPermission(2) }
                .then(
                    Commands.literal("state")
                        .executes { context -> showState(context) }
                )
                .then(sessionCommands.localNode())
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
                .then(matchCommands.node())
                .then(
                    Commands.literal("wand")
                        .executes { context -> giveWand(context, SvoexIndexedBlockType.LOOT_CONTAINER.id, "common_t1") }
                        .then(
                            Commands.argument("type", StringArgumentType.word())
                                .suggests { _, builder -> suggestAll(wandTypeIds(), builder) }
                                .executes { context ->
                                    giveWand(context, StringArgumentType.getString(context, "type"), null)
                                }
                                .then(
                                    Commands.argument("lootTableId", StringArgumentType.word())
                                        .suggests { context, builder ->
                                            suggestAll(wandPresetIds(StringArgumentType.getString(context, "type")), builder)
                                        }
                                        .executes { context ->
                                            giveWand(
                                                context,
                                                StringArgumentType.getString(context, "type"),
                                                StringArgumentType.getString(context, "lootTableId"),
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
                .then(kitCommands.node())
                .then(lootCommands.lootNode())
                .then(lootCommands.testNode())
        )
        dispatcher.register(sessionCommands.spectateNode())
    }

    private fun showState(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        if (!controller.isStateInitialized()) {
            source.sendFailure(Component.literal("[SVOEX] SvoexGameAccess is not initialized"))
            return 0
        }

        when (val state = controller.state) {
            is GameServerState.Idle -> {
                sendStateLine(source, "state=Idle activeMode=none")
                sendStateLine(source, "config testMode=${controllerConfigTestMode()} kits=${kitAdmin.listIds().joinToString()}")
            }
            is GameServerState.AwaitingWipe -> {
                sendStateLine(source, "state=AwaitingWipe mode=${state.modeId.value} map=${state.map.id} purpose=${state.purpose}")
                sendStateLine(source, "hint=waiting_for_startup_wipe_response")
            }
            is GameServerState.EditingMap -> {
                val indexedBlocks = IndexedBlocks.entries(source.server)
                val counts = indexedBlocks.groupingBy { it.type }.eachCount()
                val mapInfo = ExtractionMapDefinitionService.loadMapInfoFromDisk()
                val bounds = (mapInfo as? MapInfoResult.Success)?.bounds
                sendStateLine(source, "state=EditingMap mode=${state.modeId.value} map=${state.map.id} editSessionId=${state.editSessionId}")
                sendStateLine(source, "indexedBlocks=${indexedBlocks.size} counts=$counts")
                sendStateLine(source, "mapinfo=${if (mapInfo is MapInfoResult.Success) "ok" else "error"} bounds=${bounds ?: "-"}")
                sendStateLine(source, "next=/svoex validate -> /svoex export -> /svoex repair-from-definition -> /svo edit-stop")
            }
            is GameServerState.InGame -> {
                val extraction = state.extractionState
                if (extraction == null) {
                    sendStateLine(source, "state=InGame mode=${state.game.modeId.value} map=${state.game.mapInfo.mapId}")
                    sendStateLine(source, "timers prepEnd=${formatInstant(state.game.expectedPreparationsEnd.toEpochMilliseconds())} gameEnd=${formatInstant(state.game.expectedEnd.toEpochMilliseconds())} gameRemaining=${formatDuration(state.game.expectedEnd.toEpochMilliseconds() - nowMillis())}")
                    return 1
                }

                val definition = extraction.mapDefinition
                val poiCounts = definition?.pois?.groupingBy { it.type }?.eachCount() ?: emptyMap()
                val statusCounts = state.game.players.groupingBy { player ->
                    val card = extraction.deathCards.values.firstOrNull { it.ownerPlayerUuid == player.uuid.toString() }
                    when {
                        card == null || card.status == ExtractionDeathCardStatus.REVIVED -> "ALIVE"
                        card.status == ExtractionDeathCardStatus.CONFIRMED -> "CONFIRMED"
                        source.server.playerList.getPlayer(player.uuid) != null -> "DOWN"
                        else -> "OFFLINE"
                    }
                }.eachCount()
                val cardCounts = extraction.deathCards.values.groupingBy { it.status }.eachCount()
                val onlinePlayers = state.game.players.count { playerId -> source.server.playerList.getPlayer(playerId.uuid) != null }
                val phaseRemaining = extraction.phaseEndsAtEpochMillis - nowMillis()
                val gameRemaining = state.game.expectedEnd.toEpochMilliseconds() - nowMillis()
                sendStateLine(
                    source,
                    "state=InGame mode=extraction phase=${extraction.phase} map=${state.game.mapInfo.mapId} match=${state.game.gameId}",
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
                    "cards total=${extraction.deathCards.size} byStatus=$cardCounts",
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

    private fun controllerConfigTestMode(): Boolean = config.testMode

    private fun controllerExtractionStartKit(): String = config.extraction.startKitId

    private fun controllerExtractionReviveKit(): String = config.extraction.reviveKitId

    private fun controllerExtractionKitsPath(): String = config.extraction.kitsPath

    private fun showEditStatus(context: CommandContext<CommandSourceStack>): Int {
        val source = context.source
        val editing = currentEditingState(source) ?: return 0
        val indexedBlocks = IndexedBlocks.entries(source.server)
        val mapInfo = ExtractionMapDefinitionService.loadMapInfoFromDisk()
        val mapInfoText = if (mapInfo is MapInfoResult.Success) {
            "mapinfo=ok bounds=${mapInfo.bounds}"
        } else {
            "mapinfo=error"
        }
        val counts = indexedBlocks.groupingBy { it.type }.eachCount()
        source.sendSuccess({
            Component.literal("[SVOEX] edit map=${editing.map.id} mode=${editing.modeId.value} session=${editing.editSessionId}")
        }, false)
        source.sendSuccess({
            Component.literal("[SVOEX] edit indexedBlocks=${indexedBlocks.size} counts=$counts $mapInfoText")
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

    private fun giveWand(context: CommandContext<CommandSourceStack>, typeId: String, lootTableArg: String?): Int {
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
        val lootTableId = if (typeId == SvoexIndexedBlockType.LOOT_CONTAINER.id) {
            lootTableArg ?: LootContainerBlockEntity.DEFAULT_LOOT_TABLE_ID
        } else {
            null
        }
        if (lootTableId != null) tag.putString("svoexLootTableId", lootTableId)
        stack.setHoverName(Component.literal("SVOEX $typeId${lootTableId?.let { " [$it]" } ?: ""}"))
        player.inventory.add(stack)
        source.sendSuccess({ Component.literal("[SVOEX] Wand item given: $typeId lootTable=${lootTableId ?: "-"}") }, false)
        return 1
    }

    private fun setPreview(context: CommandContext<CommandSourceStack>, enabled: Boolean): Int {
        val source = context.source
        currentAuthoringMapId(source) ?: return 0
        val player = source.player ?: run {
            source.sendFailure(Component.literal("[SVOEX] Preview is player-only"))
            return 0
        }
        IndexedBlockPreviewRuntime.setPreview(player.uuid, enabled)
        source.sendSuccess({
            Component.literal("[SVOEX] Preview ${if (enabled) "enabled" else "disabled"}")
        }, false)
        return 1
    }

    private fun validateAuthoring(context: CommandContext<CommandSourceStack>, fix: Boolean): Int {
        val source = context.source
        currentAuthoringMapId(source) ?: return 0
        val snapshots = SvoexIndexedBlockDefinitions.snapshots(source.server)
        val mapInfo = ExtractionMapDefinitionService.loadMapInfoFromDisk() as? MapInfoResult.Success
        val report = ExtractionMapDefinitionService.validateSnapshots(mapInfo, snapshots)
        report.issues.forEach { issue ->
            logValidationIssue(issue)
            sendValidationIssue(source, issue)
        }

        val message = "[SVOEX] Validation finished indexedBlocks=${snapshots.size} errors=${report.errors} warnings=${report.warnings} fixed=false"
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

        val snapshots = SvoexIndexedBlockDefinitions.snapshots(source.server)
        logger.info("[SVOEX] Export started mapId=$mapId")
        logger.info("[SVOEX] Export scanned indexedBlocks=${snapshots.size}")
        source.sendSuccess({
            Component.literal("[SVOEX] Export started mapId=$mapId indexedBlocks=${snapshots.size}")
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
                    "[SVOEX] Export finished containers=${counts[SvoexIndexedBlockType.LOOT_CONTAINER.id] ?: 0} " +
                        "revive=${counts[SvoexIndexedBlockType.REVIVE_BEACON.id] ?: 0} " +
                        "bounty=${counts[SvoexIndexedBlockType.BOUNTY_TERMINAL.id] ?: 0} " +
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
        if (!controller.isStateInitialized()) {
            source.sendFailure(Component.literal("[SVOEX] SvoexGameAccess is not initialized"))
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
        val repaired = controller.repairExtractionIndexedBlocksFromDefinition(mapId)
        if (!repaired) {
            source.sendFailure(Component.literal("[SVOEX] Repair failed: generated definition not found for map=$mapId"))
            return 0
        }
        source.sendSuccess({ Component.literal("[SVOEX] Repair from definition requested map=$mapId") }, true)
        logger.info("[SVOEX] Repair from definition requested by=${source.textName} mapId=$mapId")
        return 1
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

    /** Map authoring is normally restricted to edit mode, with one deliberate exception for local SVOEX matches. */
    private fun currentAuthoringMapId(source: CommandSourceStack): String? {
        if (!controller.isStateInitialized()) {
            source.sendFailure(Component.literal("[SVOEX] SvoexGameAccess is not initialized"))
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
        if (!controller.isStateInitialized()) {
            source.sendFailure(Component.literal("[SVOEX] SvoexGameAccess is not initialized"))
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
        if (!controller.isStateInitialized()) {
            source.sendFailure(Component.literal("[SVOEX] SvoexGameAccess is not initialized"))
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
            SvoexIndexedBlockType.LOOT_CONTAINER.id -> SvoexContent.LOOT_CONTAINER_ITEM
            SvoexIndexedBlockType.REVIVE_BEACON.id -> SvoexContent.REVIVE_BEACON_ITEM
            SvoexIndexedBlockType.BOUNTY_TERMINAL.id -> SvoexContent.BOUNTY_TERMINAL_ITEM
            SvoexIndexedBlockType.SQUAD_SPAWN_MARKER.id -> SvoexContent.SQUAD_SPAWN_MARKER_ITEM
            SvoexIndexedBlockType.EXTRACTION_ZONE_MARKER.id -> SvoexContent.EXTRACTION_ZONE_MARKER_ITEM
            SvoexContent.BlockIds.REINFORCED_CONCRETE -> SvoexContent.REINFORCED_CONCRETE_ITEM
            SvoexContent.BlockIds.REINFORCED_METAL -> SvoexContent.REINFORCED_METAL_ITEM
            SvoexContent.BlockIds.REINFORCED_GLASS -> SvoexContent.REINFORCED_GLASS_ITEM
            else -> null
        }
    }

    private fun wandTypeIds(): List<String> {
        return listOf(
            SvoexIndexedBlockType.LOOT_CONTAINER.id,
            SvoexIndexedBlockType.REVIVE_BEACON.id,
            SvoexIndexedBlockType.BOUNTY_TERMINAL.id,
            SvoexIndexedBlockType.SQUAD_SPAWN_MARKER.id,
            SvoexIndexedBlockType.EXTRACTION_ZONE_MARKER.id,
            SvoexContent.BlockIds.REINFORCED_CONCRETE,
            SvoexContent.BlockIds.REINFORCED_METAL,
            SvoexContent.BlockIds.REINFORCED_GLASS,
        )
    }

    private fun wandPresetIds(typeId: String): Collection<String> {
        if (typeId == SvoexIndexedBlockType.LOOT_CONTAINER.id) {
            return ExtractionLootService.loadLootTables().keys.sorted()
        }
        return emptyList()
    }


    private fun suggestAll(values: Iterable<String>, builder: SuggestionsBuilder): CompletableFuture<Suggestions> {
        val remaining = builder.remainingLowerCase
        values
            .filter { it.lowercase().startsWith(remaining) }
            .forEach { builder.suggest(it) }
        return builder.buildFuture()
    }

    private val LOCAL_DEFAULT_MAP_ID = "singleplayer"
}
