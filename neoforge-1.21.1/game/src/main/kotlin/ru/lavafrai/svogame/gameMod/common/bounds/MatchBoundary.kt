package ru.lavafrai.svogame.gameMod.common.bounds

import ru.lavafrai.svogame.gameMod.shared.modes.ctfRules
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.common.map.mapVehicle
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.ctf.model.ctfState
import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryNetwork
import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryStatePacket
import ru.lavafrai.svogame.gameMod.ctf.usecases.BoundsPenaltySource
import ru.lavafrai.svogame.gameMod.shared.api.SvoTeamResolver
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.trigger.TriggerMode
import ru.lavafrai.svogame.shared.models.BoundaryViolation
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import java.util.UUID

internal fun GameServerState.InGame.preparing(): Boolean = when (game.modeId) {
    GameModeIds.CTF -> ctfState?.phase == GamePhase.Preparation
    GameModeIds.TRIGGER -> TriggerMode.phase(this) == "Preparation"
    else -> false
}

/** Server thread only. The timer belongs to one participant, side, life and match. */
class MatchBoundary(
    server: MinecraftServer,
    config: ServerConfig,
    private val logger: Logger,
    private val findPlayer: (UUID) -> ServerPlayer? = { server.playerList.getPlayer(it) },
    private val send: (ServerPlayer, CtfBoundaryStatePacket) -> Unit = CtfBoundaryNetwork::sendToPlayer,
    private val timeout: (ServerPlayer) -> Boolean = { BoundsPenaltySource.applyTo(it) },
    private val returnToSpawn: (ServerPlayer) -> Unit,
) {
    private val defaultLimit = config.ctf.outOfBoundsSeconds.coerceIn(1L, 86_400L) * 20L
    private var limit = defaultLimit
    private val inactive get() = CtfBoundaryStatePacket(false, 0, limit * TICK_MS, 0)
    private val warnings = mutableMapOf<UUID, Warning>()
    private val returns = mutableMapOf<UUID, PendingReturn>()
    private class PendingReturn(val player: ServerPlayer, val team: String)
    private var matchId: UUID? = null
    private var tick = 0L

    private class Warning(
        val player: ServerPlayer, val team: String, val start: Long,
        var reason: BoundaryViolation, var seen: Long = -1,
    )

    private fun track(game: ru.lavafrai.svogame.shared.models.game.status.OngoingGame) {
        val gameId = game.gameId
        if (matchId == gameId) return
        clear()
        limit = if (game.modeId == GameModeIds.CTF && game.matchBootSpec != null) game.ctfRules.outOfBoundsSeconds * 20L else defaultLimit
        matchId = gameId
    }

    private fun fighter(player: ServerPlayer): Boolean = !player.isRemoved && player.isAlive &&
        !player.isSpectator && !SvoTeamResolver.hasObserverAccess(player)

    /** Recheck actual positions, including a rider who left after the last warning tick.
     * Called on both a timed start and an admin skip. Never move a mount. */
    fun endPreparation(current: GameServerState.InGame) {
        val game = current.game
        track(game)
        for (id in game.players) {
            val player = findPlayer(id.uuid)?.takeIf(::fighter) ?: continue
            val team = SvoTeamResolver.resolve(player, game.modeId.value).teamId ?: continue
            val zones = game.mapInfo.zonesFor(team) ?: continue
            if (!zones.outsideBase(player.serverLevel().dimension().location().toString(),
                    player.x, player.y, player.z, player.mapVehicle() != null)) continue
            returns[id.uuid] = PendingReturn(player, team)
        }
        warnings.entries.removeIf { (id, warning) ->
            if (id !in returns && warning.reason != BoundaryViolation.PREPARATION) false
            else {
                findPlayer(id)?.let { send(it, inactive) }
                true
            }
        }
        completeReturns(current)
    }

    private fun completeReturns(current: GameServerState.InGame) {
        if (returns.isEmpty()) return
        val game = current.game
        returns.entries.removeIf { (id, pending) ->
            val player = pending.player
            if (findPlayer(id) !== player || !fighter(player) || game.players.none { it.uuid == id } ||
                SvoTeamResolver.resolve(player, game.modeId.value).teamId != pending.team) return@removeIf true
            if (player.isPassenger) player.stopRiding()
            // Some vehicle hooks can veto a dismount this tick. Retry only for the same life and side.
            if (player.isPassenger) return@removeIf false
            player.fallDistance = 0f
            player.deltaMovement = net.minecraft.world.phys.Vec3.ZERO
            returnToSpawn(player)
            logger.info("[SVO][bounds] Returned {} to {} base at combat start", id, pending.team)
            true
        }
    }

    fun tick(current: GameServerState.InGame) {
        val game = current.game
        if (game.modeId != GameModeIds.CTF && game.modeId != GameModeIds.TRIGGER) return clear()
        track(game)
        completeReturns(current)
        val preparing = current.preparing()
        // Server ticks stop during a pause. A lag spike must not consume the grace period.
        tick++
        for (id in game.players) {
            val player = findPlayer(id.uuid) ?: continue
            if (!fighter(player)) continue
            val team = SvoTeamResolver.resolve(player, game.modeId.value).teamId ?: continue
            val reason = game.mapInfo.violation(
                team, player.serverLevel().dimension().location().toString(),
                player.x, player.y, player.z, player.mapVehicle() != null, preparing,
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
                    player.displayClientMessage(Component.literal(when (reason) {
                        BoundaryViolation.FORBIDDEN -> "Вы не покинули запретную зону вовремя."
                        BoundaryViolation.PREPARATION -> "Вы не вернулись на базу до окончания отсчёта."
                        BoundaryViolation.OUTSIDE -> "Вы не вернулись на карту вовремя."
                    }), false)
                    logger.info("[SVO][bounds] Timeout player={} team={} violation={}", id.uuid, team, reason)
                }
                if (timeout(player)) {
                    warnings.remove(id.uuid)
                    send(player, inactive)
                } else {
                    send(player, CtfBoundaryStatePacket(true, 0, limit * TICK_MS,
                        elapsed * TICK_MS, reason == BoundaryViolation.FORBIDDEN, reason == BoundaryViolation.PREPARATION))
                }
            } else if (elapsed % SYNC_TICKS == 0L || reason != warning.reason) {
                warning.reason = reason
                send(player, CtfBoundaryStatePacket(true, (limit - elapsed) * TICK_MS, limit * TICK_MS,
                    elapsed * TICK_MS, reason == BoundaryViolation.FORBIDDEN, reason == BoundaryViolation.PREPARATION))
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
        returns.clear()
        matchId = null
        tick = 0L
    }

    fun hasWarnings(): Boolean = warnings.isNotEmpty() || returns.isNotEmpty()

    private companion object {
        const val TICK_MS = 50L
        const val SYNC_TICKS = 5L
    }
}
