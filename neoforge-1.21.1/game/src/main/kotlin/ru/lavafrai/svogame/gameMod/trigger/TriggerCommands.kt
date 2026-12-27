package ru.lavafrai.svogame.gameMod.trigger

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import kotlinx.serialization.json.Json
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.commands.arguments.EntityArgument
import net.minecraft.network.chat.Component
import ru.lavafrai.svogame.gameMod.bootstrap.runtime.EventServerRuntime
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.common.startup.StartupConnector
import ru.lavafrai.svogame.shared.models.*
import ru.lavafrai.svogame.shared.models.match.*
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import java.io.File
import java.util.UUID

/** Operator-only commands. Local starts never request a wipe or send players through the proxy. */
class TriggerCommands(
    private val config: ServerConfig,
    private val runtime: () -> EventServerRuntime?,
) {
    fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
        val root = Commands.literal("svotrigger").requires { it.hasPermission(2) }
            .then(Commands.literal("status").executes { ctx ->
                execute(ctx) { it.currentTrigger?.status ?: "Нет матча trigger" }
            })
            .then(Commands.literal("skipprep").executes { ctx ->
                execute(ctx) { it.skipTriggerPreparation(); "Подготовка пропущена" }
            })
            .then(Commands.literal("stop").executes { ctx ->
                execute(ctx) {
                    checkNotNull(it.currentTrigger) { "Нет матча trigger" }
                    it.finishGame(null)
                    "Матч остановлен"
                }
            })
        if (config.testMode) {
            for (name in listOf("demo", "start")) {
                root.then(Commands.literal(name).then(
                    Commands.argument("sides", IntegerArgumentType.integer(2, 3)).executes { ctx ->
                        execute(ctx) { start(ctx, it, name == "demo") }
                    }
                ))
            }
            for (name in listOf("add", "switch")) {
                root.then(Commands.literal(name).then(Commands.argument("player", EntityArgument.player())
                    .then(Commands.argument("side", StringArgumentType.word())
                        .suggests { _, builder -> SharedSuggestionProvider.suggest(TriggerSides.names.keys + TriggerSides.OBSERVER, builder) }
                        .executes { ctx ->
                            execute(ctx) { rt ->
                                val player = EntityArgument.getPlayer(ctx, "player")
                                val side = StringArgumentType.getString(ctx, "side")
                                val game = checkNotNull(rt.getOngoingGameOrNull()) { "Нет матча" }
                                rt.changeTriggerRoster(AddPlayerRequest(player.uuid.toPlayerId(), player.scoreboardName,
                                    SvoTeam.Spectators, side, game.gameId.toString(), transfer = name == "switch"))
                                "${player.scoreboardName} → $side"
                            }
                        })))
            }
        }
        dispatcher.register(root)
    }

    private fun execute(ctx: CommandContext<CommandSourceStack>, command: (EventServerRuntime) -> String): Int {
        val source = ctx.source
        return try {
            val server = requireNotNull(runtime()?.takeIf { it.server === source.server && it.isStateInitialized() }) {
                "Контроллер SVO отключён. Проверьте enabled и singleplayerDevelopment в svo_game_config.json."
            }
            val message = command(server)
            source.sendSuccess({ Component.literal(message) }, false)
            1
        } catch (e: Exception) {
            source.sendFailure(Component.literal(e.message ?: "Не удалось выполнить команду trigger"))
            0
        }
    }

    private fun start(ctx: CommandContext<CommandSourceStack>, rt: EventServerRuntime, demo: Boolean): String {
        val count = IntegerArgumentType.getInteger(ctx, "sides")
        val ids = rt.server.playerList.players.map { it.uuid.toPlayerId() }
        val sides = TriggerSides.roster(count).sides.mapIndexed { i, side ->
            side.copy(players = ids.filterIndexed { index, _ -> index % count == i })
        }
        val info = if (demo) {
            val level = ctx.source.level
            val pos = ctx.source.position
            val dim = level.dimension().location().toString()
            val block = net.minecraft.core.BlockPos.containing(pos)
            val spawn = Coordinates(dim, block.x.toLong(), block.y.toLong(), block.z.toLong())
            val box = AABB(dim, spawn.x - 500, level.minBuildHeight.toLong(), spawn.z - 500,
                spawn.x + 499, level.maxBuildHeight.toLong() - 1, spawn.z + 499)
            MapInfoResult.Success("trigger_demo", "", "", spawn, spawn, attackRespawnZone = box, bounds = box,
                trigger = TriggerMap(spawn.x + 0.5, spawn.z + 0.5, sides.associate { it.id to spawn }, dim))
        } else {
            when (val loaded = StartupConnector(Json { ignoreUnknownKeys = true }).loadMapInfo(File(config.mapsConfigPath))) {
                is MapInfoResult.Success -> loaded
                is MapInfoResult.Error -> error(loaded.errorMessage)
            }
        }
        val spec = MatchBootSpec(UUID.randomUUID(), GameModeIds.TRIGGER, MapId(info.mapId), MatchRoster(sides))
        val request = PrepareGameRequest(spec.matchId, spec.modeId, ids, emptyList(), emptyList(), emptyList(), spec)
        rt.startTrigger(request, info).getOrThrow()
        return "Trigger · ${info.mapId} · сторон $count · игроков ${ids.size}"
    }
}
