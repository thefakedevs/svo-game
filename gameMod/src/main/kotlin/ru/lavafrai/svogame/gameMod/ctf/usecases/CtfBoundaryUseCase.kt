package ru.lavafrai.svogame.gameMod.ctf.usecases

import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryNetwork
import kotlinx.datetime.Clock
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.GameType
import net.minecraftforge.registries.ForgeRegistries
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryStatePacket
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.shared.models.AABB as MapAABB
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Owns CTF map-boundary warnings and their timeout consequences. */
class CtfBoundaryUseCase(
    private val server: MinecraftServer,
    private val teams: TeamManager,
    private val config: ServerConfig,
    private val logger: Logger,
) {
    private val warnings = ConcurrentHashMap<UUID, BoundaryWarning>()

    fun tick(current: GameServerState.InGame) {
        if (current.game.modeId != GameModeIds.CTF) return

        val zones = listOf(current.game.mapInfo.bounds)
        val timeoutMillis = config.ctf.outOfBoundsSeconds.coerceAtLeast(1L) * 1_000L
        val now = Clock.System.now().toEpochMilliseconds()
        val onlineUuids = server.playerList.players.map(ServerPlayer::getUUID).toSet()

        for (player in server.playerList.players) {
            if (!shouldCheck(player, current) || isInsideAnyZone(player, zones)) {
                clearWarning(player, timeoutMillis)
                continue
            }

            val warning = warnings[player.uuid] ?: BoundaryWarning(now).also { started ->
                warnings[player.uuid] = started
                logger.info("[SVO][ctf] Player left map bounds player=${player.name.string} uuid=${player.uuid}")
            }
            val elapsedMillis = (now - warning.startedAtEpochMillis).coerceAtLeast(0L)
            val remainingMillis = (timeoutMillis - elapsedMillis).coerceAtLeast(0L)

            if (remainingMillis <= 0L) {
                warnings.remove(player.uuid)
                CtfBoundaryNetwork.sendToPlayer(player, inactivePacket(timeoutMillis))
                player.displayClientMessage(Component.literal("You died outside the map boundary."), false)
                logger.info("[SVO][ctf] Boundary timeout expired player=${player.name.string} uuid=${player.uuid}")
                player.kill()
                continue
            }

            CtfBoundaryNetwork.sendToPlayer(
                player,
                CtfBoundaryStatePacket(
                    active = true,
                    remainingMillis = remainingMillis,
                    totalMillis = timeoutMillis,
                    outsideElapsedMillis = elapsedMillis,
                ),
            )
        }

        warnings.keys.removeIf { it !in onlineUuids }
    }

    fun clear() {
        if (warnings.isEmpty()) return
        val timeoutMillis = config.ctf.outOfBoundsSeconds.coerceAtLeast(1L) * 1_000L
        val activeUuids = warnings.keys.toSet()
        for (player in server.playerList.players) {
            if (player.uuid in activeUuids) {
                CtfBoundaryNetwork.sendToPlayer(player, inactivePacket(timeoutMillis))
            }
        }
        warnings.clear()
    }

    fun hasWarnings(): Boolean = warnings.isNotEmpty()

    private fun shouldCheck(player: ServerPlayer, current: GameServerState.InGame): Boolean {
        if (player.isSpectator || player.gameMode.gameModeForPlayer == GameType.SPECTATOR) return false
        if (current.game.players.none { it.uuid == player.uuid }) return false
        return teams.getPlayerTeam(player) == SvoTeam.Attack || teams.getPlayerTeam(player) == SvoTeam.Defense
    }

    private fun isInsideAnyZone(player: ServerPlayer, zones: List<MapAABB>): Boolean {
        val dimension = normalizeDimension(player.serverLevel().dimension().location().toString())
        val ignoreY = isRidingSuperbWarfareVehicle(player)
        return zones.any { zone ->
            if (normalizeDimension(zone.dimension) != dimension) return@any false
            player.x >= zone.minX && player.x <= zone.maxX + 1.0 &&
                (ignoreY || (player.y >= zone.minY && player.y <= zone.maxY + 1.0)) &&
                player.z >= zone.minZ && player.z <= zone.maxZ + 1.0
        }
    }

    private fun isRidingSuperbWarfareVehicle(player: ServerPlayer): Boolean =
        isSuperbWarfareVehicleChain(player.vehicle) ||
            (player.rootVehicle != player && isSuperbWarfareVehicleChain(player.rootVehicle))

    private fun isSuperbWarfareVehicleChain(start: Entity?): Boolean {
        var vehicle = start
        val visited = HashSet<UUID>()
        while (vehicle != null && visited.add(vehicle.uuid)) {
            if (isSuperbWarfareVehicle(vehicle)) return true
            vehicle = vehicle.vehicle
        }
        return false
    }

    private fun isSuperbWarfareVehicle(entity: Entity): Boolean {
        val key = ForgeRegistries.ENTITY_TYPES.getKey(entity.type)
        val namespace = key?.namespace?.lowercase().orEmpty()
        val path = key?.path?.lowercase().orEmpty()
        val classNames = entityClassNames(entity)
        val hasVehicleClass = classNames.any {
            it.contains(".entity.vehicle.") || it.endsWith(".vehicleentity") || it.endsWith(".geovehicleentity")
        }
        return classNames.any { it.startsWith(SUPERB_WARFARE_VEHICLE_PACKAGE) } ||
            (namespace.contains("superbwarfare") && hasVehicleClass) ||
            (path.contains("vehicle") && classNames.any { it.contains("warfare") })
    }

    private fun entityClassNames(entity: Entity): List<String> {
        val classNames = mutableListOf<String>()
        var type: Class<*>? = entity.javaClass
        while (type != null) {
            classNames += type.name.lowercase()
            type = type.superclass
        }
        return classNames
    }

    private fun clearWarning(player: ServerPlayer, timeoutMillis: Long) {
        val warning = warnings.remove(player.uuid) ?: return
        CtfBoundaryNetwork.sendToPlayer(player, inactivePacket(timeoutMillis))
        logger.info(
            "[SVO][ctf] Player returned inside map bounds player=${player.name.string} uuid=${player.uuid} outsideMillis=${Clock.System.now().toEpochMilliseconds() - warning.startedAtEpochMillis}",
        )
    }

    private fun inactivePacket(timeoutMillis: Long) = CtfBoundaryStatePacket(
        active = false,
        remainingMillis = 0L,
        totalMillis = timeoutMillis.coerceAtLeast(1L),
        outsideElapsedMillis = 0L,
    )

    private fun normalizeDimension(dimension: String) = dimension.removePrefix("minecraft:")

    private data class BoundaryWarning(val startedAtEpochMillis: Long)

    private companion object {
        const val SUPERB_WARFARE_VEHICLE_PACKAGE = "com.atsuishio.superbwarfare.entity.vehicle."
    }
}
