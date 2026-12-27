package ru.lavafrai.svogame.gameMod.ctf.usecases

import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.data.TeamSpawn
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
    internal fun target(player: ServerPlayer, game: OngoingGame): TeamSpawn? {
        val team = teams.getPlayerTeam(player) ?: return null
        val spawnPos = spawnForTeam(team, game)
        val level = levelForDimension(spawnPos.dimension) ?: server.overworld()
        return TeamSpawn(level, spawnPos)
    }

    fun teleportPlayerToSpawn(player: ServerPlayer, game: OngoingGame) {
        target(player, game)?.teleport(player)
    }

    fun teleportAttackPlayersIfTooFar(game: OngoingGame) {
        // Maps with explicit preparation areas use the common per-side return instead.
        if (!game.mapInfo.zonesFor("attack")?.preparationZones.isNullOrEmpty()) return
        val attackRespawnZone = game.mapInfo.attackRespawnZone
        val maxDistance = ATTACK_RESPAWN_MAX_DISTANCE

        for (playerId in game.players) {
            val player = server.playerList.getPlayer(playerId.uuid) ?: continue
            if (!player.isAlive || player.isSpectator || teams.getPlayerTeam(player) != SvoTeam.Attack) continue
            if (ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver.hasObserverAccess(player)) continue

            val closestX = player.x.coerceIn(attackRespawnZone.minX.toDouble(), attackRespawnZone.maxX + 1.0)
            val closestY = player.y.coerceIn(attackRespawnZone.minY.toDouble(), attackRespawnZone.maxY + 1.0)
            val closestZ = player.z.coerceIn(attackRespawnZone.minZ.toDouble(), attackRespawnZone.maxZ + 1.0)
            val distanceSquared = (player.x - closestX) * (player.x - closestX) +
                (player.y - closestY) * (player.y - closestY) +
                (player.z - closestZ) * (player.z - closestZ)

            if (!attackRespawnZone.sameDimension(player.serverLevel().dimension().location().toString()) ||
                distanceSquared > maxDistance * maxDistance) {
                if (player.isPassenger) player.stopRiding()
                if (player.isPassenger) continue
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
