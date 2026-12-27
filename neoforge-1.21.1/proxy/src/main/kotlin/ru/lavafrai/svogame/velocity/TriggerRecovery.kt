package ru.lavafrai.svogame.velocity

import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.game.status.SvoGameStatus
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.TriggerSides
import ru.lavafrai.svogame.shared.models.match.participants
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.velocity.util.JedisConnectionHolder

/** Pub/sub is best effort. Reconcile from the server snapshot after a proxy restart
 * and use the persisted finish if the outbound notification was missed. */
class TriggerRecovery(
    private val plugin: SvoVelocityPlugin,
    private val redis: JedisConnectionHolder,
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable private class State(val match: Match? = null)
    @Serializable private class Match(val game: OngoingGame)

    fun start() = plugin.pluginScope.launch {
        var reported = false
        while (isActive) {
            try {
                reconcile()
                reported = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!reported) plugin.logger.warn("Trigger state sync failed ({})", e.javaClass.simpleName)
                reported = true
            }
            delay(10_000)
        }
    }

    fun reconcile() {
        val before = plugin.getStatus()
        val active = (before as? SvoGameStatus.InGame)?.ongoingGame
        if (before !is SvoGameStatus.Idle && active?.modeId != GameModeIds.TRIGGER) return
        val client = redis.pooled()
        if (active != null) {
            val result = client.get(RedisPaths.LAST_TRIGGER_RESULT)?.let { json.decodeFromString<GameFinishedResponse>(it) }
            if (result != null && result.game.gameId == active.gameId && result.returnAfterMs <= System.currentTimeMillis()) {
                plugin.finishGame(result)
                return
            }
        }
        if (plugin.triggerLobby.pending) return
        val game = client.get(RedisPaths.SERVER_STATE_PATH)?.let { json.decodeFromString<State>(it).match?.game } ?: return
        if (game.modeId != GameModeIds.TRIGGER || game.result != null || game == active) return
        val spec = requireNotNull(game.matchBootSpec)
        check(game.gameId == spec.matchId && spec.modeId == game.modeId)
        TriggerSides.validate(spec.roster)
        check(game.players == spec.roster.participants())
        plugin.restoreTrigger(before, game)
    }
}
