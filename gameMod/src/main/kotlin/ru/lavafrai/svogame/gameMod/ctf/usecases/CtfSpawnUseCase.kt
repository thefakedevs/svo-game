package ru.lavafrai.svogame.gameMod.ctf.usecases

import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.util.toCoordinates
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import kotlin.math.sqrt

/** Owns CTF spawn teleports and attack spawn-zone pullback rules. */
class CtfSpawnUseCase(
    private val server: MinecraftServer,
    private val teams: TeamManager,
    private val logger: Logger,
) {
    fun teleportPlayerToSpawn(player: ServerPlayer, game: OngoingGame) {
        val team = teams.getPlayerTeam(player) ?: return
        val spawnPos = spawnForTeam(team, game)
        val level = levelForDimension(spawnPos.dimension) ?: server.overworld()
        player.teleportTo(
            level,
            spawnPos.x.toDouble() + 0.5,
            spawnPos.y.toDouble() + 0.5,
            spawnPos.z.toDouble() + 0.5,
            player.yRot,
            player.xRot,
        )
    }

    fun teleportAttackPlayersIfTooFar(game: OngoingGame) {
        val attackRespawnZone = game.mapInfo.attackRespawnZone
        val maxDistance = ATTACK_RESPAWN_MAX_DISTANCE

        for (playerId in game.players) {
            val player = server.playerList.getPlayer(playerId.uuid) ?: continue
            if (teams.getPlayerTeam(player) != SvoTeam.Attack) continue

            val closestX = player.x.coerceIn(attackRespawnZone.minX.toDouble(), attackRespawnZone.maxX.toDouble())
            val closestY = player.y.coerceIn(attackRespawnZone.minY.toDouble(), attackRespawnZone.maxY.toDouble())
            val closestZ = player.z.coerceIn(attackRespawnZone.minZ.toDouble(), attackRespawnZone.maxZ.toDouble())
            val distanceSquared = (player.x - closestX) * (player.x - closestX) +
                (player.y - closestY) * (player.y - closestY) +
                (player.z - closestZ) * (player.z - closestZ)

            if (distanceSquared > maxDistance * maxDistance) {
                logger.info("Attack player ${player.name.string} is too far from attackRespawnZone (distance=${sqrt(distanceSquared)}). Teleporting to spawn.")
                teleportPlayerToSpawn(player, game)
            }
        }
    }

    private fun spawnForTeam(team: SvoTeam, game: OngoingGame): Coordinates {
        return when (team) {
            SvoTeam.Attack -> game.mapInfo.attackRespawn
            SvoTeam.Defense -> game.mapInfo.defenseRespawn
            SvoTeam.Spectators -> toCoordinates(server.overworld(), server.overworld().sharedSpawnPos)
        }
    }

    private fun levelForDimension(dimension: String): ServerLevel? {
        val normalized = if (dimension.contains(":")) dimension else "minecraft:$dimension"
        val location = ResourceLocation.tryParse(normalized) ?: return null
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, location))
    }

    private companion object {
        const val ATTACK_RESPAWN_MAX_DISTANCE = 20.0
    }
}
