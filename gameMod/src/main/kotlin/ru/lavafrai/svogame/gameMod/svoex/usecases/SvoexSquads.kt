package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import java.util.UUID

/** Single SVOEX squad/team resolver. Online players are read from scoreboard; state is only an offline fallback. */
class SvoexSquads(
    private val server: MinecraftServer,
    private val teams: TeamManager,
) {
    fun squadIdOf(player: ServerPlayer, extraction: ExtractionMatchState): String? =
        teamIdOf(player, extraction)?.takeUnless { it == TeamManager.EXTRACTION_OBSERVERS_TEAM_ID }

    fun squadIdOf(playerUuid: UUID, extraction: ExtractionMatchState): String? =
        teamIdOf(playerUuid, extraction)?.takeUnless { it == TeamManager.EXTRACTION_OBSERVERS_TEAM_ID }

    @Suppress("UNUSED_PARAMETER")
    fun teamIdOf(player: ServerPlayer, extraction: ExtractionMatchState): String? {
        return scoreboardTeamId(player)
    }

    fun teamIdOf(playerUuid: UUID, extraction: ExtractionMatchState): String? {
        val online = server.playerList.getPlayer(playerUuid)
        if (online != null) return scoreboardTeamId(online)
        return extraction.playerTeamCache[playerUuid.toString()] ?: rosterTeamId(playerUuid, extraction)
    }

    fun cachePlayerTeam(player: ServerPlayer, extraction: ExtractionMatchState): ExtractionMatchState {
        val key = player.uuid.toString()
        val teamId = scoreboardTeamId(player)
        return if (teamId == null) {
            extraction.copy(playerTeamCache = extraction.playerTeamCache - key)
        } else {
            extraction.copy(playerTeamCache = extraction.playerTeamCache + (key to teamId))
        }
    }

    fun isSquadParticipant(player: ServerPlayer, extraction: ExtractionMatchState): Boolean =
        squadIdOf(player, extraction) != null

    fun isSquadParticipant(playerUuid: UUID, extraction: ExtractionMatchState): Boolean =
        squadIdOf(playerUuid, extraction) != null

    fun isObserver(player: ServerPlayer, extraction: ExtractionMatchState): Boolean =
        teamIdOf(player, extraction) == TeamManager.EXTRACTION_OBSERVERS_TEAM_ID

    fun allSquadIds(extraction: ExtractionMatchState): Set<String> {
        val rosterIds = extraction.roster.sides.map { it.id }
        val cachedIds = extraction.playerTeamCache.values.filter { it != TeamManager.EXTRACTION_OBSERVERS_TEAM_ID }
        return (rosterIds + cachedIds + teams.extractionSquadIds()).toSet()
    }

    fun memberUuids(squadId: String, extraction: ExtractionMatchState): List<UUID> {
        val roster = extraction.roster.sides
            .filter { it.id == squadId }
            .flatMap { side -> side.players.map { it.uuid } }
        val cached = extraction.playerTeamCache
            .filterValues { it == squadId }
            .keys
            .mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
        val online = server.playerList.players
            .filter { teams.getExtractionSquadId(it) == squadId }
            .map { it.uuid }
        return (roster + cached + online).distinct()
    }

    fun onlinePlayers(squadId: String, extraction: ExtractionMatchState): List<ServerPlayer> =
        server.playerList.players.filter { player -> squadIdOf(player, extraction) == squadId }

    fun livingOnlinePlayers(squadId: String, extraction: ExtractionMatchState): List<ServerPlayer> =
        onlinePlayers(squadId, extraction).filter { player ->
            (extraction.playerStatuses[player.uuid.toString()] ?: ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus.ALIVE) ==
                ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus.ALIVE
        }

    private fun scoreboardTeamId(player: ServerPlayer): String? {
        teams.getExtractionSquadId(player)?.let { return it }
        if (teams.isExtractionObserver(player)) return TeamManager.EXTRACTION_OBSERVERS_TEAM_ID
        return null
    }

    private fun rosterTeamId(playerUuid: UUID, extraction: ExtractionMatchState): String? {
        if (extraction.roster.spectators.any { it.uuid == playerUuid }) return TeamManager.EXTRACTION_OBSERVERS_TEAM_ID
        return extraction.roster.sides.firstOrNull { side -> side.players.any { it.uuid == playerUuid } }?.id
    }
}
