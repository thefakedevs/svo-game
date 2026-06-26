package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.Level
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.common.startup.StartupConnector
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionMapDefinitionService
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockDefinitions
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.toPlayerId
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import ru.lavafrai.svogame.shared.models.match.MatchRoster
import ru.lavafrai.svogame.shared.models.match.MatchSide
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import ru.lavafrai.svogame.shared.models.AABB as MapAABB
import java.util.UUID

/** Owns singleplayer-development SVOEX edit/match session flow. */
class SvoexLocalSessionUseCase(
    private val config: ServerConfig,
    private val logger: Logger,
    private val startup: StartupConnector,
    private val stateProvider: () -> GameServerState,
    private val turnState: (GameServerState) -> Unit,
    private val prepareGame: (PrepareGameRequest) -> Unit,
    private val isExtractionActive: () -> Boolean,
    private val preparePlayer: (ServerPlayer) -> Unit,
    private val teleportPlayerToSpawn: (ServerPlayer) -> Unit,
) {
    fun isSingleplayerDevelopment(player: ServerPlayer? = null): Boolean {
        val dedicated = player?.server?.isDedicatedServer ?: false
        return !dedicated && config.singleplayerDevelopment
    }

    fun startEdit(player: ServerPlayer, mapId: String): Result<Unit> {
        validateEnabled(player).onFailure { return Result.failure(it) }

        when (val current = stateProvider()) {
            is GameServerState.Idle -> Unit
            is GameServerState.EditingMap -> {
                if (current.map.id == mapId) return Result.success(Unit)
                return Result.failure(IllegalStateException("Already editing map '${current.map.id}'"))
            }
            else -> return Result.failure(IllegalStateException("Stop the current SVOEX session before starting edit mode"))
        }

        startup.setLocalMapInfo(createLocalMapInfo(player, mapId))
        turnState(
            GameServerState.EditingMap(
                map = MapId(mapId),
                modeId = GameModeIds.EXTRACTION,
                editSessionId = UUID.randomUUID(),
            )
        )
        logger.info("[SVOEX] Local edit session started mapId=$mapId player=${player.uuid}")
        return Result.success(Unit)
    }

    fun startMatch(player: ServerPlayer, mapId: String): Result<Unit> {
        validateEnabled(player).onFailure { return Result.failure(it) }

        val mapInfo = when (val current = stateProvider()) {
            is GameServerState.Idle -> createLocalMapInfo(player, mapId).also(startup::setLocalMapInfo)
            is GameServerState.EditingMap -> {
                if (current.map.id != mapId) {
                    return Result.failure(IllegalStateException("Currently editing '${current.map.id}', not '$mapId'"))
                }
                startup.loadMapInfo() as? MapInfoResult.Success
                    ?: return Result.failure(IllegalStateException("Local map information is unavailable"))
            }
            else -> return Result.failure(IllegalStateException("Stop the current SVOEX session before starting a match"))
        }

        if (stateProvider() is GameServerState.EditingMap) {
            val definition = ExtractionMapDefinitionService.buildDefinition(
                mapId = mapId,
                mapInfo = mapInfo,
                pois = SvoexIndexedBlockDefinitions.snapshots(player.server),
            )
            ExtractionMapDefinitionService.exportDefinition(definition)
            turnState(GameServerState.Idle)
        }

        val playerId = player.uuid.toPlayerId()
        val roster = MatchRoster(
            sides = listOf(
                MatchSide(
                    id = "local",
                    displayName = player.name.string,
                    squadId = "local",
                    players = listOf(playerId),
                )
            )
        )
        val matchId = UUID.randomUUID()
        val bootSpec = MatchBootSpec(
            matchId = matchId,
            modeId = GameModeIds.EXTRACTION,
            mapId = MapId(mapId),
            roster = roster,
        )
        prepareGame(
            PrepareGameRequest(
                gameId = matchId,
                modeId = GameModeIds.EXTRACTION,
                players = listOf(playerId),
                attackTeam = emptyList(),
                defenseTeam = emptyList(),
                spectatorTeam = emptyList(),
                matchBootSpec = bootSpec,
            )
        )
        if (stateProvider() !is GameServerState.InGame || !isExtractionActive()) {
            return Result.failure(IllegalStateException("Local extraction match could not be prepared"))
        }

        preparePlayer(player)
        teleportPlayerToSpawn(player)
        logger.info("[SVOEX] Local match started mapId=$mapId matchId=$matchId player=${player.uuid}")
        return Result.success(Unit)
    }

    fun stop(): Result<Unit> {
        if (!config.singleplayerDevelopment) {
            return Result.failure(IllegalStateException("Singleplayer development is disabled in svo_game_config.json"))
        }
        if (stateProvider() is GameServerState.Idle) return Result.success(Unit)
        turnState(GameServerState.Idle)
        logger.info("[SVOEX] Local session stopped")
        return Result.success(Unit)
    }

    private fun validateEnabled(player: ServerPlayer): Result<Unit> {
        if (!isSingleplayerDevelopment(player)) {
            return Result.failure(IllegalStateException("Singleplayer development is disabled in svo_game_config.json"))
        }
        if (player.serverLevel().dimension() != Level.OVERWORLD) {
            return Result.failure(IllegalStateException("Local SVOEX maps must be started from the overworld"))
        }
        return Result.success(Unit)
    }

    private fun createLocalMapInfo(player: ServerPlayer, mapId: String): MapInfoResult.Success {
        val pos = player.blockPosition()
        val dimension = player.serverLevel().dimension().location().toString()
        val radius = LOCAL_MAP_RADIUS
        val coordinates = Coordinates(dimension, pos.x.toLong(), pos.y.toLong(), pos.z.toLong())
        return MapInfoResult.Success(
            mapId = mapId,
            archivePath = "singleplayer",
            extractPath = "singleplayer",
            attackRespawn = coordinates,
            defenseRespawn = coordinates,
            attackRespawnZone = MapAABB(dimension, coordinates.x - 8, coordinates.y - 4, coordinates.z - 8, coordinates.x + 8, coordinates.y + 4, coordinates.z + 8),
            bounds = MapAABB(dimension, coordinates.x - radius, -64, coordinates.z - radius, coordinates.x + radius, 320, coordinates.z + radius),
        )
    }

    private companion object {
        const val LOCAL_MAP_RADIUS = 256L
    }
}
