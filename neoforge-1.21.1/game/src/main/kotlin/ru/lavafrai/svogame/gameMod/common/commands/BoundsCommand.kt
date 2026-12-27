package ru.lavafrai.svogame.gameMod.common.commands

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import kotlinx.serialization.json.Json
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.arguments.coordinates.Vec3Argument
import net.minecraft.network.chat.Component
import net.minecraft.world.phys.Vec3
import ru.lavafrai.svogame.gameMod.common.config.loadConfig
import ru.lavafrai.svogame.gameMod.common.bounds.preparing
import ru.lavafrai.svogame.gameMod.common.startup.BoundaryCatalog
import ru.lavafrai.svogame.gameMod.common.startup.StartupConnector
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import java.io.File

/** Read-only operator preview. Never loads chunks or mutates a running match. */
internal object BoundsCommand {
    fun node(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal("bounds")
        .executes { inspect(it.source, null, it.source.position) }
        .then(Commands.literal("check").then(Commands.argument("team", StringArgumentType.string())
            .suggests { _, builder -> builder.suggest("attack").suggest("defense").suggest("blue").suggest("red").suggest("green").buildFuture() }
            .then(Commands.argument("position", Vec3Argument.vec3(false)).executes {
                inspect(it.source, StringArgumentType.getString(it, "team"), Vec3Argument.getVec3(it, "position"))
            })))

    private fun inspect(source: CommandSourceStack, requested: String?, pos: Vec3): Int {
        fun fail(message: String): Int {
            source.sendFailure(Component.literal(message))
            return 0
        }
        val match = SvoTeamResolver.activeMatch(source.server)
        val game = match?.game
        val trigger = game?.modeId == GameModeIds.TRIGGER
        if (game != null && game.modeId != GameModeIds.CTF && !trigger) return fail("В текущем режиме границы отключены.")
        val map = game?.mapInfo ?: run {
            val path = if (File("svo_game_config.json").isFile)
                loadConfig()?.mapsConfigPath ?: return fail("Ошибка в svo_game_config.json") else "maps.json"
            StartupConnector(Json { ignoreUnknownKeys = true }).loadMapInfo(File(path)) as? MapInfoResult.Success
                ?: return fail("Нет активного матча. Проверьте mapinfo.json и каталог карт.")
        }
        if (!trigger && map.trigger == null) BoundaryCatalog.validateCtf(map, source.server)?.let { return fail(it) }
        val team = requested ?: source.player?.let { SvoTeamResolver.resolve(it, game?.modeId?.value ?: GameModeIds.CTF.value).teamId }
        if (requested != null && requested !in setOf("attack", "defense", "defence", "svo_attack", "svo_defence", "svo_defense")
            && requested !in map.teamZones && map.trigger?.spawns?.containsKey(requested) != true) return fail("Неизвестная команда $requested")
        val dim = source.level.dimension().location().toString()
        val verdict = map.violation(team, dim, pos.x, pos.y, pos.z, false, match?.preparing() == true)?.name ?: "ALLOWED"
        val protected = map.safezones.any { it.contains(dim, pos.x, pos.y, pos.z) }
        val mode = if (game == null) "preview" else "match"
        source.sendSuccess({ Component.literal(
            "SVO bounds ${map.mapId} ${team ?: "common"} $verdict safezone=$protected [$mode, on foot] $dim $pos"
        ) }, false)
        return 1
    }
}
