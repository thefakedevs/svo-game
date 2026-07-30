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

/** Owns CTF map-boundary warnings and their timeout consequences. */
class CtfBoundaryUseCase(
    private val server: MinecraftServer,
    private val teams: TeamManager,
    private val config: ServerConfig,
    private val logger: Logger,
) {
    /** Accessed only from the server thread. Keeping this non-concurrent avoids needless overhead in the tick path. */
    private val warnings = mutableMapOf<UUID, BoundaryWarning>()
    private var tickCounter = 0

    fun tick(current: GameServerState.InGame) {
        if (current.game.modeId != GameModeIds.CTF) return

        // Bounds do not need 20 updates per second. Checking every 5 ticks keeps the
        // timeout accurate enough while reducing scoreboard/entity/network work.
        if (++tickCounter % CHECK_INTERVAL_TICKS != 0) return

        val zone = current.game.mapInfo.bounds
        val timeoutMillis = timeoutMillis()
        val now = Clock.System.now().toEpochMilliseconds()
        val shouldSynchronizeAllPlayers = tickCounter % FULL_SYNC_INTERVAL_TICKS == 0
        val onlinePlayers = current.game.players.mapNotNull { playerId ->
            server.playerList.getPlayer(playerId.uuid)
        }
        val onlineUuids = onlinePlayers.asSequence().map(ServerPlayer::getUUID).toSet()

        for (player in onlinePlayers) {
            if (!shouldCheck(player) || isInsideZone(player, zone)) {
                clearWarning(player, timeoutMillis)
                if (shouldSynchronizeAllPlayers) {
                    CtfBoundaryNetwork.sendToPlayer(player, inactivePacket(timeoutMillis))
                }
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

            if (shouldSynchronizeAllPlayers || warning.shouldSendPacket(now)) {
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
        }

        warnings.keys.removeIf { it !in onlineUuids }

        if (shouldSynchronizeAllPlayers) {
            val gamePlayerUuids = onlineUuids
            server.playerList.players
                .asSequence()
                .filter { player -> player.uuid !in gamePlayerUuids }
                .forEach { player ->
                    CtfBoundaryNetwork.sendToPlayer(player, inactivePacket(timeoutMillis))
                }
        }
    }

    fun clear() {
        if (warnings.isEmpty()) return
        val timeoutMillis = timeoutMillis()
        val activeUuids = warnings.keys.toSet()
        for (player in server.playerList.players) {
            if (player.uuid in activeUuids) {
                CtfBoundaryNetwork.sendToPlayer(player, inactivePacket(timeoutMillis))
            }
        }
        warnings.clear()
        tickCounter = 0
    }

    fun hasWarnings(): Boolean = warnings.isNotEmpty()

    private fun shouldCheck(player: ServerPlayer): Boolean {
        if (player.isSpectator || player.gameMode.gameModeForPlayer == GameType.SPECTATOR) return false
        val team = teams.getPlayerTeam(player)
        return team == SvoTeam.Attack || team == SvoTeam.Defense
    }

    private fun isInsideZone(player: ServerPlayer, zone: MapAABB): Boolean {
        val dimension = normalizeDimension(player.serverLevel().dimension().location().toString())
        val ignoreY = isRidingSuperbWarfareVehicle(player)
        if (normalizeDimension(zone.dimension) != dimension) return false
        return player.x >= zone.minX && player.x <= zone.maxX + 1.0 &&
            (ignoreY || (player.y >= zone.minY && player.y <= zone.maxY + 1.0)) &&
            player.z >= zone.minZ && player.z <= zone.maxZ + 1.0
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

    private fun timeoutMillis(): Long =
        config.ctf.outOfBoundsSeconds
            .coerceIn(1L, MAX_TIMEOUT_SECONDS)
            .let { seconds -> seconds * MILLIS_PER_SECOND }

    private fun normalizeDimension(dimension: String) = dimension.removePrefix("minecraft:")

    private data class BoundaryWarning(
        val startedAtEpochMillis: Long,
        var lastPacketAtEpochMillis: Long = Long.MIN_VALUE,
    ) {
        fun shouldSendPacket(now: Long): Boolean {
            if (lastPacketAtEpochMillis != Long.MIN_VALUE &&
                now - lastPacketAtEpochMillis < PACKET_INTERVAL_MILLIS
            ) return false
            lastPacketAtEpochMillis = now
            return true
        }
    }

    private companion object {
        const val CHECK_INTERVAL_TICKS = 5
        const val FULL_SYNC_INTERVAL_TICKS = 5 * 20
        const val PACKET_INTERVAL_MILLIS = 250L
        const val MILLIS_PER_SECOND = 1_000L
        const val MAX_TIMEOUT_SECONDS = 24L * 60L * 60L
        const val SUPERB_WARFARE_VEHICLE_PACKAGE = "com.atsuishio.superbwarfare.entity.vehicle."
    }
}
