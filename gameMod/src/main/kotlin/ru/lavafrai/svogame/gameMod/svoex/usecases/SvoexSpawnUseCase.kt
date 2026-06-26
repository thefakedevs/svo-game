package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionMapDefinitionService
import ru.lavafrai.svogame.gameMod.svoex.definition.ExtractionPoiDefinition
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame

/** Owns SVOEX spawn and squad-spawn teleport rules. */
class SvoexSpawnUseCase(
    private val server: MinecraftServer,
    private val logger: Logger,
) {
    fun shouldTeleportPlayerToSpawn(player: ServerPlayer, extraction: ExtractionMatchState): Boolean {
        if (!isSquadParticipant(player, extraction)) return false
        val status = extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        return status == ExtractionPlayerStatus.ALIVE
    }

    fun teleportPlayerToSpawn(player: ServerPlayer, extraction: ExtractionMatchState): Boolean {
        val sideIndex = extraction.roster.sides.indexOfFirst { side ->
            side.players.any { it.uuid == player.uuid }
        }.coerceAtLeast(0)
        val side = extraction.roster.sides.getOrNull(sideIndex)
        val squadId = side?.let { it.squadId ?: it.id }
        val playerIndexInSide = side?.players?.indexOfFirst { it.uuid == player.uuid }?.coerceAtLeast(0) ?: 0

        val existingSquadmate = if (squadId != null) {
            livingOnlinePlayersInSquad(squadId, extraction)
                .filter { it.uuid != player.uuid }
                .minByOrNull { it.distanceToSqr(player.x, player.y, player.z) }
        } else {
            null
        }
        if (existingSquadmate != null) {
            val (offsetX, offsetZ) = spawnOffset(playerIndexInSide)
            player.teleportTo(
                existingSquadmate.serverLevel(),
                existingSquadmate.x + offsetX,
                existingSquadmate.y,
                existingSquadmate.z + offsetZ,
                existingSquadmate.yRot,
                player.xRot,
            )
            logger.info(
                "[SVOEX] Player teleported near living squadmate playerUuid=${player.uuid} squad=$squadId squadmate=${existingSquadmate.uuid} pos=${existingSquadmate.x + offsetX},${existingSquadmate.y},${existingSquadmate.z + offsetZ}"
            )
            return true
        }

        val spawnPoi = chooseSpawnForNewSquad(extraction, sideIndex, player.uuid)
        if (spawnPoi == null) {
            logger.warn("[SVOEX] No extraction squad spawn marker available, using world spawn playerUuid=${player.uuid} squad=$squadId squadIndex=$sideIndex")
            teleportToWorldSpawn(player)
            return true
        }
        val level = levelForDimension(spawnPoi.dimension)
        if (level == null) {
            logger.warn("[SVOEX] Extraction squad spawn marker has unknown dimension, using world spawn playerUuid=${player.uuid} poiId=${spawnPoi.id} dimension=${spawnPoi.dimension}")
            teleportToWorldSpawn(player)
            return true
        }

        val spawnX = spawnPoi.pos.x.toDouble() + 0.5
        val spawnY = spawnPoi.pos.y.toDouble() + 1.0
        val spawnZ = spawnPoi.pos.z.toDouble() + 0.5
        val (offsetX, offsetZ) = spawnOffset(playerIndexInSide)
        val yaw = spawnPoi.facing?.let(::facingToYaw) ?: player.yRot
        player.teleportTo(
            level,
            spawnX + offsetX,
            spawnY,
            spawnZ + offsetZ,
            yaw,
            player.xRot,
        )
        logger.info(
            "[SVOEX] Player teleported to extraction spawn playerUuid=${player.uuid} squad=$squadId squadIndex=$sideIndex poiId=${spawnPoi.id} dimension=${spawnPoi.dimension} selection=farthest_from_alive"
        )
        return true
    }
    private fun isSquadParticipant(player: ServerPlayer, extraction: ExtractionMatchState): Boolean {
        return extraction.roster.sides.any { side -> side.players.any { it.uuid == player.uuid } }
    }

    private fun livingOnlinePlayersInSquad(squadId: String, extraction: ExtractionMatchState): List<ServerPlayer> {
        val side = extraction.roster.sides.firstOrNull { (it.squadId ?: it.id) == squadId } ?: return emptyList()
        return side.players
            .filter { playerId -> (extraction.playerStatuses[playerId.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE) == ExtractionPlayerStatus.ALIVE }
            .mapNotNull { playerId -> server.playerList.getPlayer(playerId.uuid) }
    }

    private fun chooseSpawnForNewSquad(
        extraction: ExtractionMatchState,
        sideIndex: Int,
        spawningPlayerUuid: java.util.UUID,
    ): ExtractionPoiDefinition? {
        val spawnPois = extraction.mapDefinition
            ?.pois
            ?.filter { it.type == ExtractionMapDefinitionService.RUNTIME_SQUAD_SPAWN }
            ?.sortedBy { it.id }
            ?.takeIf { it.isNotEmpty() }
            ?: return null

        val alivePlayers = server.playerList.players
            .filter { player -> player.uuid != spawningPlayerUuid }
            .filter { player -> (extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE) == ExtractionPlayerStatus.ALIVE }
        if (alivePlayers.isEmpty()) {
            return spawnPois[sideIndex % spawnPois.size]
        }

        return spawnPois.maxWithOrNull(
            compareBy<ExtractionPoiDefinition> { poi ->
                alivePlayers.minOf { player -> spawnDistanceSqr(poi, player) }
            }.thenBy { poi -> poi.id }
        )
    }

    private fun spawnDistanceSqr(poi: ExtractionPoiDefinition, player: ServerPlayer): Double {
        val dx = poi.pos.x.toDouble() + 0.5 - player.x
        val dy = poi.pos.y.toDouble() + 1.0 - player.y
        val dz = poi.pos.z.toDouble() + 0.5 - player.z
        return dx * dx + dy * dy + dz * dz
    }

    private fun spawnOffset(playerIndexInSide: Int): Pair<Double, Double> {
        val ring = playerIndexInSide / 4
        val step = 1.35 + ring * 0.75
        return when (playerIndexInSide % 4) {
            0 -> 0.0 to 0.0
            1 -> step to 0.0
            2 -> 0.0 to step
            else -> step to step
        }
    }

    private fun teleportToWorldSpawn(player: ServerPlayer) {
        val level = server.overworld()
        val spawn = level.sharedSpawnPos
        player.teleportTo(
            level,
            spawn.x.toDouble() + 0.5,
            spawn.y.toDouble() + 0.5,
            spawn.z.toDouble() + 0.5,
            player.yRot,
            player.xRot,
        )
        logger.info("[SVOEX] Player teleported to world spawn playerUuid=${player.uuid} pos=${spawn.x},${spawn.y},${spawn.z}")
    }

    private fun levelForDimension(dimension: String): ServerLevel? {
        val normalized = if (dimension.contains(":")) dimension else "minecraft:$dimension"
        val location = ResourceLocation.tryParse(normalized) ?: return null
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, location))
    }

    private fun facingToYaw(facing: String): Float {
        return when (facing.lowercase()) {
            "south" -> 0.0f
            "west" -> 90.0f
            "north" -> 180.0f
            "east" -> -90.0f
            else -> 0.0f
        }
    }
}
