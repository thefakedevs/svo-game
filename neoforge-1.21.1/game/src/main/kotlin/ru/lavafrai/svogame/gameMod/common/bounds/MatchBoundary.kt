package ru.lavafrai.svogame.gameMod.common.bounds

import ru.lavafrai.svogame.gameMod.ctf.usecases.BoundsPenaltySource

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryNetwork
import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryStatePacket
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.shared.models.BoundaryViolation
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import java.util.UUID

/** Server thread only. The timer belongs to one participant, side, life and match. */
class MatchBoundary(
    server: MinecraftServer,
    config: ServerConfig,
    private val logger: Logger,
    private val findPlayer: (UUID) -> ServerPlayer? = { server.playerList.getPlayer(it) },
    private val send: (ServerPlayer, CtfBoundaryStatePacket) -> Unit = CtfBoundaryNetwork::sendToPlayer,
    private val timeout: (ServerPlayer) -> Boolean = { BoundsPenaltySource.applyTo(it) },
) {
    private val limit = config.ctf.outOfBoundsSeconds.coerceIn(1L, 86_400L) * 20L
    private val inactive = CtfBoundaryStatePacket(false, 0, limit * TICK_MS, 0)
    private val warnings = mutableMapOf<UUID, Warning>()
    private var matchId: UUID? = null
    private var tick = 0L

    private class Warning(
        val player: ServerPlayer, val team: String, val start: Long,
        var reason: BoundaryViolation, var seen: Long = -1,
    )

    fun tick(current: GameServerState.InGame) {
        val game = current.game
        if (game.modeId != GameModeIds.CTF && game.modeId != GameModeIds.TRIGGER) return clear()
        if (matchId != game.gameId) {
            clear()
            matchId = game.gameId
        }
        // Server ticks stop during a pause. A lag spike must not consume the grace period.
        tick++
        for (id in game.players) {
            val player = findPlayer(id.uuid) ?: continue
            if (player.isRemoved || !player.isAlive || player.isSpectator || SvoTeamResolver.hasObserverAccess(player)) continue
            val team = SvoTeamResolver.resolve(player, game.modeId.value).teamId ?: continue
            val reason = game.mapInfo.violation(
                team, player.serverLevel().dimension().location().toString(),
                player.x, player.y, player.z, ridingVehicle(player),
            ) ?: continue

            val old = warnings[id.uuid]
            val warning = if (old == null || old.player !== player || old.team != team) {
                logger.debug("[SVO][bounds] {} entered {} on {}", id.uuid, reason, team)
                Warning(player, team, tick, reason).also { warnings[id.uuid] = it }
            } else old
            if (warning.seen == tick) continue
            warning.seen = tick
            val elapsed = tick - warning.start
            if (elapsed >= limit) {
                // Dimension transfer and dismount hooks can temporarily prevent a penalty.
                // Keep the expired deadline; avoid spamming either chat or damage events.
                if (elapsed % SYNC_TICKS != 0L) continue
                if (elapsed == limit) {
                    player.displayClientMessage(Component.literal(if (reason == BoundaryViolation.FORBIDDEN)
                        "Вы не покинули запретную зону вовремя." else "Вы не вернулись на карту вовремя."), false)
                    logger.info("[SVO][bounds] Timeout player={} team={} violation={}", id.uuid, team, reason)
                }
                if (timeout(player)) {
                    warnings.remove(id.uuid)
                    send(player, inactive)
                } else {
                    send(player, CtfBoundaryStatePacket(true, 0, limit * TICK_MS,
                        elapsed * TICK_MS, reason == BoundaryViolation.FORBIDDEN))
                }
            } else if (elapsed % SYNC_TICKS == 0L || reason != warning.reason) {
                warning.reason = reason
                send(player, CtfBoundaryStatePacket(true, (limit - elapsed) * TICK_MS, limit * TICK_MS,
                    elapsed * TICK_MS, reason == BoundaryViolation.FORBIDDEN))
            }
        }

        // A missing participant, changed dimension back into play, observer, death or
        // removal from the roster must also dismiss any previous warning immediately.
        warnings.entries.removeIf { (uuid, warning) ->
            if (warning.seen == tick) false else {
                findPlayer(uuid)?.let { send(it, inactive) }
                true
            }
        }
    }

    fun clear() {
        warnings.keys.forEach { id -> findPlayer(id)?.let { send(it, inactive) } }
        warnings.clear()
        matchId = null
        tick = 0L
    }

    fun hasWarnings(): Boolean = warnings.isNotEmpty()

    private fun ridingVehicle(player: ServerPlayer): Boolean {
        var mount = player.vehicle
        while (mount != null) {
            if (mount is VehicleEntity) return true
            mount = mount.vehicle
        }
        return false
    }

    private companion object {
        const val TICK_MS = 50L
        const val SYNC_TICKS = 5L
    }
}
