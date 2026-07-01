package ru.lavafrai.svogame.gameMod.svoex.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.BoolArgumentType
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.suggestion.SuggestionProvider
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.arguments.EntityArgument
import net.minecraft.commands.arguments.UuidArgument
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.GameType
import net.minecraft.server.level.ServerLevel
import ru.lavafrai.svogame.gameMod.bootstrap.controllers.MatchController
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.svoex.content.SvoexContent
import ru.lavafrai.svogame.gameMod.svoex.item.DogTagData
import ru.lavafrai.svogame.gameMod.svoex.map.ExtractionMapRenderer
import ru.lavafrai.svogame.gameMod.svoex.map.MapRenderMode
import ru.lavafrai.svogame.gameMod.svoex.spectator.SvoexSpectatorBridge
import ru.lavafrai.svogame.gameMod.svoex.state.SvoexPlayerLifeState
import ru.lavafrai.svogame.gameMod.svoex.state.SvoexPlayerStateStorage

class SvoexCommand {
    fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
        dispatcher.register(
            Commands.literal("svoex")
                .requires { source -> source.hasPermission(2) }
                .then(
                    Commands.literal("state")
                        .then(
                            Commands.literal("get")
                                .then(
                                    Commands.argument("player", EntityArgument.player())
                                        .executes { context -> showPlayerState(context.source, EntityArgument.getPlayer(context, "player")) }
                                )
                        )
                        .then(
                            Commands.literal("set")
                                .then(
                                    Commands.argument("player", EntityArgument.player())
                                        .then(Commands.literal("alive").executes { context -> setPlayerState(context.source, EntityArgument.getPlayer(context, "player"), SvoexPlayerLifeState.ALIVE) })
                                        .then(Commands.literal("down").executes { context -> setPlayerState(context.source, EntityArgument.getPlayer(context, "player"), SvoexPlayerLifeState.DOWN) })
                                        .then(Commands.literal("eliminated").executes { context -> setPlayerState(context.source, EntityArgument.getPlayer(context, "player"), SvoexPlayerLifeState.ELIMINATED) })
                                        .then(Commands.literal("elliminated").executes { context -> setPlayerState(context.source, EntityArgument.getPlayer(context, "player"), SvoexPlayerLifeState.ELIMINATED) })
                                )
                        )
                )
                .then(
                    Commands.literal("phase")
                        .then(Commands.literal("get").executes { context -> showPhase(context.source) })
                        .then(Commands.literal("skip").executes { context -> skipPhase(context.source) })
                )
                .then(
                    Commands.literal("map")
                        .then(
                            Commands.literal("render")
                                .executes { context -> renderMap(context.source, MapRenderMode.TACTICAL, null) }
                                .then(
                                    Commands.argument("minX", IntegerArgumentType.integer())
                                        .then(
                                            Commands.argument("minZ", IntegerArgumentType.integer())
                                                .then(
                                                    Commands.argument("maxX", IntegerArgumentType.integer())
                                                        .then(
                                                            Commands.argument("maxZ", IntegerArgumentType.integer())
                                                                .executes { context -> renderMap(context.source, MapRenderMode.TACTICAL, boundsFromArgs(context, 1)) }
                                                                .then(
                                                                    Commands.argument("scaleFactor", IntegerArgumentType.integer(1, 8))
                                                                        .executes { context -> renderMap(context.source, MapRenderMode.TACTICAL, boundsFromArgs(context, IntegerArgumentType.getInteger(context, "scaleFactor"))) }
                                                                )
                                                        )
                                                )
                                        )
                                )
                                .then(
                                    Commands.argument("mode", StringArgumentType.word())
                                        .suggests(RENDER_MODE_SUGGESTIONS)
                                        .executes { context -> renderMap(context.source, modeFromArgs(context) ?: return@executes 0, null) }
                                        .then(
                                            Commands.argument("minX", IntegerArgumentType.integer())
                                                .then(
                                                    Commands.argument("minZ", IntegerArgumentType.integer())
                                                        .then(
                                                            Commands.argument("maxX", IntegerArgumentType.integer())
                                                                .then(
                                                                    Commands.argument("maxZ", IntegerArgumentType.integer())
                                                                        .executes { context -> renderMap(context.source, modeFromArgs(context) ?: return@executes 0, boundsFromArgs(context, 1)) }
                                                                        .then(
                                                                            Commands.argument("scaleFactor", IntegerArgumentType.integer(1, 8))
                                                                                .executes { context -> renderMap(context.source, modeFromArgs(context) ?: return@executes 0, boundsFromArgs(context, IntegerArgumentType.getInteger(context, "scaleFactor"))) }
                                                                        )
                                                                )
                                                        )
                                                )
                                        )
                                )
                        )
                )
                .then(
                    Commands.literal("dogtag")
                        .then(Commands.literal("show").executes { context -> show(context.source) })
                        .then(
                            Commands.literal("set")
                                .then(
                                    Commands.literal("owner")
                                        .then(
                                            Commands.argument("player", EntityArgument.player())
                                                .executes { context ->
                                                    val owner = EntityArgument.getPlayer(context, "player")
                                                    mutateDogTag(context.source) { tag ->
                                                        tag.putUUID(DogTagData.OWNER_UUID, owner.uuid)
                                                        tag.putString(DogTagData.OWNER_SHOW_NAME, owner.name.string)
                                                        owner.scoreboard
                                                            .getPlayersTeam(owner.scoreboardName)
                                                            ?.name
                                                            ?.let(TeamManager::extractionSquadIdFromTeamName)
                                                            ?.let { tag.putString(DogTagData.TEAM_ID, it) }
                                                    }
                                                }
                                        )
                                )
                                .then(
                                    Commands.literal("ownerUuid")
                                        .then(
                                            Commands.argument("uuid", UuidArgument.uuid())
                                                .executes { context ->
                                                    mutateDogTag(context.source) { tag ->
                                                        tag.putUUID(DogTagData.OWNER_UUID, UuidArgument.getUuid(context, "uuid"))
                                                    }
                                                }
                                        )
                                )
                                .then(
                                    Commands.literal("ownerShowName")
                                        .then(
                                            Commands.argument("name", StringArgumentType.greedyString())
                                                .executes { context ->
                                                    mutateDogTag(context.source) { tag ->
                                                        tag.putString(
                                                            DogTagData.OWNER_SHOW_NAME,
                                                            StringArgumentType.getString(context, "name"),
                                                        )
                                                    }
                                                }
                                        )
                                )
                                .then(
                                    Commands.literal("allowsRevive")
                                        .then(
                                            Commands.argument("value", BoolArgumentType.bool())
                                                .executes { context ->
                                                    mutateDogTag(context.source) { tag ->
                                                        tag.putBoolean(
                                                            DogTagData.ALLOWS_REVIVE,
                                                            BoolArgumentType.getBool(context, "value"),
                                                        )
                                                    }
                                                }
                                        )
                                )
                                .then(
                                    Commands.literal("teamId")
                                        .then(
                                            Commands.argument("teamId", StringArgumentType.string())
                                                .executes { context ->
                                                    mutateDogTag(context.source) { tag ->
                                                        tag.putString(DogTagData.TEAM_ID, StringArgumentType.getString(context, "teamId"))
                                                    }
                                                }
                                        )
                                )
                                .then(
                                    Commands.literal("isSquadWipe")
                                        .then(
                                            Commands.argument("value", BoolArgumentType.bool())
                                                .executes { context ->
                                                    mutateDogTag(context.source) { tag ->
                                                        tag.putBoolean(
                                                            DogTagData.IS_SQUAD_WIPE,
                                                            BoolArgumentType.getBool(context, "value"),
                                                        )
                                                    }
                                                }
                                        )
                                )
                        )
                        .then(
                            Commands.literal("clear")
                                .then(
                                    Commands.literal("ownerUuid")
                                        .executes { context -> clearDogTagField(context.source, DogTagData.OWNER_UUID) }
                                )
                                .then(
                                    Commands.literal("ownerShowName")
                                        .executes { context -> clearDogTagField(context.source, DogTagData.OWNER_SHOW_NAME) }
                                )
                                .then(
                                    Commands.literal("allowsRevive")
                                        .executes { context -> clearDogTagField(context.source, DogTagData.ALLOWS_REVIVE) }
                                )
                                .then(
                                    Commands.literal("teamId")
                                        .executes { context -> clearDogTagField(context.source, DogTagData.TEAM_ID) }
                                )
                                .then(
                                    Commands.literal("isSquadWipe")
                                        .executes { context -> clearDogTagField(context.source, DogTagData.IS_SQUAD_WIPE) }
                                )
                                .then(Commands.literal("all").executes { context -> clearAll(context.source) })
                        )
                )
        )
    }


    private val RENDER_MODE_SUGGESTIONS = SuggestionProvider<CommandSourceStack> { _, builder ->
        val remaining = builder.remainingLowerCase
        MapRenderMode.commandNames
            .filter { it.startsWith(remaining) }
            .forEach(builder::suggest)
        builder.buildFuture()
    }

    private fun modeFromArgs(context: com.mojang.brigadier.context.CommandContext<CommandSourceStack>): MapRenderMode? {
        val value = StringArgumentType.getString(context, "mode")
        val mode = MapRenderMode.fromCommand(value)
        if (mode == null) {
            context.source.sendFailure(Component.literal("Unknown map render mode: $value. Available: ${MapRenderMode.availableList()}"))
        }
        return mode
    }

    private fun boundsFromArgs(context: com.mojang.brigadier.context.CommandContext<CommandSourceStack>, scaleFactor: Int): ru.lavafrai.svogame.gameMod.svoex.map.EventMapBounds =
        ExtractionMapRenderer.boundsFor(
            minX = IntegerArgumentType.getInteger(context, "minX"),
            minZ = IntegerArgumentType.getInteger(context, "minZ"),
            maxX = IntegerArgumentType.getInteger(context, "maxX"),
            maxZ = IntegerArgumentType.getInteger(context, "maxZ"),
            scaleFactor = scaleFactor,
        )

    private fun renderMap(source: CommandSourceStack, mode: MapRenderMode, requestedBounds: ru.lavafrai.svogame.gameMod.svoex.map.EventMapBounds?): Int {
        val level = source.level as? ServerLevel ?: run {
            source.sendFailure(Component.literal("This command can only run on a server level"))
            return 0
        }
        val bounds = requestedBounds ?: ExtractionMapRenderer.defaultRenderBounds()
        return try {
            val metadata = ExtractionMapRenderer.render(level, bounds, mode) { message ->
                source.sendSuccess({ Component.literal(message) }, false)
            }
            source.sendSuccess({
                Component.literal("Extraction map rendered: mode=${metadata.mode.commandName}, file=${metadata.imagePath}, hash=${metadata.imageHash}, bounds=${metadata.bounds}")
            }, true)
            1
        } catch (error: Exception) {
            source.sendFailure(Component.literal("Extraction map render failed: ${error.message}"))
            0
        }
    }

    private fun showPhase(source: CommandSourceStack): Int {
        val controller = currentController(source) ?: return 0
        val snapshot = controller.getExtractionPhaseSnapshot()
        if (snapshot == null) {
            source.sendFailure(Component.translatable("svoex.phase.command.not_active"))
            return 0
        }
        source.sendSuccess({
            Component.translatable(
                "svoex.phase.command.current",
                Component.translatable(phaseNameKey(snapshot.phase)),
                formatDuration(snapshot.remainingMillis),
                formatServerTime(snapshot.endsAt),
            )
        }, false)
        if (snapshot.selectedEvacuationZones.isNotEmpty()) {
            source.sendSuccess({
                Component.translatable(
                    "svoex.phase.command.evacuation_zones",
                    snapshot.selectedEvacuationZones.size,
                    snapshot.selectedEvacuationZones.joinToString { zone -> "${zone.dimension} ${zone.x} ${zone.y} ${zone.z}" },
                )
            }, false)
        }
        if (snapshot.evacuatedPlayers.isNotEmpty()) {
            source.sendSuccess({
                Component.translatable(
                    "svoex.phase.command.evacuated_players",
                    snapshot.evacuatedPlayers.size,
                    snapshot.evacuatedPlayers.joinToString(),
                )
            }, false)
        }
        return 1
    }

    private fun skipPhase(source: CommandSourceStack): Int {
        val controller = currentController(source) ?: return 0
        val result = controller.skipExtractionPhase()
        if (result == null) {
            source.sendFailure(Component.translatable("svoex.phase.command.not_active"))
            return 0
        }
        val newPhase = result.newPhase
        if (result.finishMatch || newPhase == null) {
            source.sendSuccess({ Component.translatable("svoex.phase.command.skipped_finish", Component.translatable(phaseNameKey(result.oldPhase))) }, true)
            return 1
        }
        source.sendSuccess({
            Component.translatable(
                "svoex.phase.command.skipped",
                Component.translatable(phaseNameKey(result.oldPhase)),
                Component.translatable(phaseNameKey(newPhase)),
            )
        }, true)
        return 1
    }

    private fun currentController(source: CommandSourceStack): MatchController? {
        val controller = MatchRuntimeAccess.currentOrNull() as? MatchController
        if (controller == null) {
            source.sendFailure(Component.translatable("svoex.phase.command.runtime_missing"))
            return null
        }
        return controller
    }

    private fun phaseNameKey(phase: ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase): String = when (phase) {
        ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase.ACTIVE -> "svoex.phase.active"
        ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase.ESCALATION -> "svoex.phase.escalation"
        ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase.EVACUATION -> "svoex.phase.evacuation"
    }

    private fun formatDuration(millis: Long): String {
        val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return "%02d:%02d".format(minutes, seconds)
    }

    private fun formatServerTime(instant: kotlinx.datetime.Instant): String =
        java.time.Instant.ofEpochMilli(instant.toEpochMilliseconds())
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalTime()
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))

    private fun showPlayerState(source: CommandSourceStack, player: ServerPlayer): Int {
        val storage = SvoexPlayerStateStorage.data(source.server)
        val status = storage.get(player.uuid)
        val lifeState = status?.state ?: SvoexPlayerLifeState.ALIVE
        val teamId = status?.teamId ?: extractionSquadId(player) ?: "null"
        source.sendSuccess({ Component.literal("SVOEX state ${player.scoreboardName}: state=${lifeState.name.lowercase()} teamId=$teamId showName=${status?.showName ?: player.name.string}") }, false)
        return 1
    }

    private fun setPlayerState(source: CommandSourceStack, player: ServerPlayer, state: SvoexPlayerLifeState): Int {
        val teamId = extractionSquadId(player)
        when (state) {
            SvoexPlayerLifeState.ALIVE -> {
                SvoexSpectatorBridge.markAlive(player)
                if (player.gameMode.gameModeForPlayer == GameType.SPECTATOR) {
                    player.setGameMode(GameType.SURVIVAL)
                    player.setCamera(player)
                }
            }
            SvoexPlayerLifeState.DOWN -> SvoexSpectatorBridge.markDown(player, teamId)
            SvoexPlayerLifeState.ELIMINATED -> SvoexSpectatorBridge.markEliminated(player, teamId)
        }
        source.sendSuccess({ Component.literal("SVOEX state ${player.scoreboardName} -> ${state.name.lowercase()}") }, true)
        return 1
    }

    private fun extractionSquadId(player: ServerPlayer): String? =
        player.scoreboard.getPlayersTeam(player.scoreboardName)?.name?.let(TeamManager::extractionSquadIdFromTeamName)

    private fun show(source: CommandSourceStack): Int {
        val stack = dogTagInHand(source) ?: return 0
        val data = DogTagData.from(stack)
        source.sendSuccess({ Component.literal("Dog tag:") }, false)
        source.sendSuccess({ Component.literal("ownerUuid=${data.ownerUuid ?: "null"}") }, false)
        source.sendSuccess({ Component.literal("ownerShowName=${data.ownerShowName ?: "null"}") }, false)
        source.sendSuccess({ Component.literal("allowsRevive=${data.allowsRevive}") }, false)
        source.sendSuccess({ Component.literal("teamId=${data.teamId ?: "null"}") }, false)
        source.sendSuccess({ Component.literal("isSquadWipe=${data.isSquadWipe}") }, false)
        return 1
    }

    private fun mutateDogTag(source: CommandSourceStack, mutate: (CompoundTag) -> Unit): Int {
        val stack = dogTagInHand(source) ?: return 0
        mutate(stack.orCreateTag)
        source.sendSuccess({ Component.literal("Dog tag updated") }, false)
        return 1
    }

    private fun clearDogTagField(source: CommandSourceStack, key: String): Int =
        mutateDogTag(source) { tag -> tag.remove(key) }

    private fun clearAll(source: CommandSourceStack): Int {
        val stack = dogTagInHand(source) ?: return 0
        stack.tag = null
        source.sendSuccess({ Component.literal("Dog tag NBT cleared") }, false)
        return 1
    }

    private fun dogTagInHand(source: CommandSourceStack): ItemStack? {
        val player = source.playerOrException
        val stack = player.mainHandItem
        if (stack.item != SvoexContent.DOG_TAG.get()) {
            source.sendFailure(Component.literal("Hold a svoex:dog_tag in your main hand"))
            return null
        }
        return stack
    }
}
