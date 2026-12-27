package ru.lavafrai.svogame.gameMod.trigger

import net.minecraft.ChatFormatting
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.GameType
import net.minecraft.world.scores.Team
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamAssignment
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.data.TeamSpawn
import ru.lavafrai.svogame.shared.models.TriggerMap
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.MatchRoster
import ru.lavafrai.svogame.shared.models.match.TriggerSides
import ru.lavafrai.svogame.shared.models.match.sideOf

/** The match roster is authoritative. Scoreboard is its projection for name tags and armbands. */
class TriggerTeams(
    private val server: MinecraftServer,
    private val map: TriggerMap,
    var roster: MatchRoster,
) {
    private val level: ServerLevel = requireNotNull(ResourceLocation.tryParse(map.dimension)?.let {
        server.getLevel(ResourceKey.create(Registries.DIMENSION, it))
    }) { "Неизвестное измерение ${map.dimension}" }

    init {
        for (side in roster.sides) {
            val pos = map.spawns.getValue(side.id)
            require(pos.y >= level.minBuildHeight && pos.y < level.maxBuildHeight - 1) {
                "Спаун ${side.id} за пределами высоты мира"
            }
        }
    }

    fun install(): AutoCloseable {
        val board = server.overworld().scoreboard
        for (side in roster.sides) {
            val key = TeamManager.TRIGGER_TEAM_PREFIX + side.id
            val team = board.getPlayerTeam(key) ?: board.addPlayerTeam(key)
            team.displayName = Component.literal(TriggerSides.names.getValue(side.id))
            team.color = when (side.id) {
                "red" -> ChatFormatting.RED
                "green" -> ChatFormatting.GREEN
                else -> ChatFormatting.BLUE
            }
            team.nameTagVisibility = Team.Visibility.HIDE_FOR_OTHER_TEAMS
        }
        val observer = TeamManager.SPECTATOR_TEAM_NAME
        if (board.getPlayerTeam(observer) == null) board.addPlayerTeam(observer).color = ChatFormatting.GRAY
        return SvoTeamResolver.register(GameModeIds.TRIGGER.value) { player ->
            if (player.server !== server) SvoTeamAssignment.OBSERVER
            else roster.sideOf(player.uuid)?.let { SvoTeamAssignment(it) } ?: SvoTeamAssignment.OBSERVER
        }
    }

    fun assign(player: ServerPlayer, spawn: Boolean) {
        val side = roster.sideOf(player.uuid)
        val board = server.overworld().scoreboard
        val key = if (side == null) TeamManager.SPECTATOR_TEAM_NAME else TeamManager.TRIGGER_TEAM_PREFIX + side
        board.addPlayerToTeam(player.scoreboardName, requireNotNull(board.getPlayerTeam(key)))
        if (side == null) {
            if (!player.isSpectator) player.setGameMode(GameType.SPECTATOR)
            return
        }
        if (player.isSpectator) {
            val playing = if (server.defaultGameType == GameType.ADVENTURE) GameType.ADVENTURE else GameType.SURVIVAL
            player.setGameMode(playing)
        }
        if (spawn) teleport(player)
    }

    internal fun target(player: ServerPlayer): TeamSpawn? {
        val side = roster.sideOf(player.uuid) ?: return null
        return TeamSpawn(level, map.spawns.getValue(side))
    }

    fun teleport(player: ServerPlayer) {
        val spawn = target(player) ?: return
        player.stopRiding()
        spawn.teleport(player)
    }
}
