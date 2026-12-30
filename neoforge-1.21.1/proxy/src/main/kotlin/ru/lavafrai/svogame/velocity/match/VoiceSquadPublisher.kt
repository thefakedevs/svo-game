package ru.lavafrai.svogame.velocity.match

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.shared.models.match.ServerPhase
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.shared.redis.VoiceSquads
import ru.lavafrai.svogame.velocity.backend.SquadDirectory

/** Only the game server knows the listener's current side. Send membership even for split squads and solos. */
internal fun MatchView.voiceSquads(directory: SquadDirectory): VoiceSquads? {
    val id = matchId ?: return null
    val current = draft ?: return null
    if (!synced || phase != ServerPhase.IN_GAME || current.preset.mode == "extraction") return null
    // On proxy recovery an unanswered lookup is not evidence that everybody left their squad.
    // A successful empty response for online players does populate observed and clears the channels.
    if (directory.observed.isEmpty()) return null
    val members = buildMap {
        for (side in current.roster.sides) for (player in side.players) {
            directory.byUser[player.uuid]?.let { put(player.uuid, it) }
        }
    }
    return VoiceSquads(id, members)
}

/** One writer, full snapshots, no Redis calls under MatchCoordinator's lock or on a player connection. */
internal class VoiceSquadPublisher(private val publish: (VoiceSquads) -> Unit) {
    private var sent: VoiceSquads? = null
    private var sentAt = 0L

    fun update(next: VoiceSquads?, nowMs: Long, repeatMs: Long) {
        if (next == null) {
            sent = null
            return
        }
        if (next == sent && nowMs - sentAt < repeatMs) return
        publish(next)
        sent = next
        sentAt = nowMs
    }
}

internal fun MatchCoordinator.startVoiceSquads() = scope.launch {
    val publisher = VoiceSquadPublisher { snapshot ->
        plugin.jedisHolder.pooled().publish(RedisPaths.VOICE_SQUADS, Json.encodeToString(snapshot))
    }
    var failed = false
    while (isActive) {
        val settings = plugin.configHolder.config
        try {
            // Periodic replay repairs a missed publication after either side reconnects.
            publisher.update(view.voiceSquads(plugin.squads.directory), System.nanoTime() / 1_000_000L,
                settings.recovery.syncIntervalSeconds * 1000L)
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!failed) logger.warn("Cannot publish squad voice directory ({})", e.javaClass.simpleName)
            failed = true
        }
        delay(if (failed) settings.recovery.retryRedisMs.toLong() else settings.tuning.clockIntervalMs.toLong())
    }
}
