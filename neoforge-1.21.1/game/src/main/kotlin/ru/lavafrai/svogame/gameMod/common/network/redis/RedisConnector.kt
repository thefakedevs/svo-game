package ru.lavafrai.svogame.gameMod.common.network.redis

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import redis.clients.jedis.exceptions.JedisConnectionException
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.common.network.EventServerCommand
import ru.lavafrai.svogame.gameMod.common.network.NetworkConnector
import ru.lavafrai.svogame.gameMod.common.network.channel.MessageChannel
import ru.lavafrai.svogame.gameMod.common.network.channel.redis.RedisMessageChannel
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.EventServerCapabilities
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.requests.AddPlayerRequest
import ru.lavafrai.svogame.shared.models.requests.CancelTriggerRequest
import ru.lavafrai.svogame.shared.models.requests.CancelTriggerResponse
import ru.lavafrai.svogame.shared.models.requests.EditStopRequest
import ru.lavafrai.svogame.shared.models.requests.PregameWipeRequest
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import ru.lavafrai.svogame.shared.models.responses.AddPlayerResponse
import ru.lavafrai.svogame.shared.models.responses.EditStopResponse
import ru.lavafrai.svogame.shared.models.responses.GameFinishedResponse
import ru.lavafrai.svogame.shared.models.responses.PregameWipeResponse
import ru.lavafrai.svogame.shared.models.responses.PrepareGameResponse
import ru.lavafrai.svogame.shared.models.report.ReportRecordingRequest
import ru.lavafrai.svogame.shared.models.report.ReportRecordingResponse
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.shared.redis.VoiceSquads

class RedisConnector(
    val config: ServerConfig,
    val scope: CoroutineScope,
    val json: Json,
    val logger: Logger,
    private val channel: MessageChannel = RedisMessageChannel(
        redisUrl = config.redisUrl,
        config = config,
        scope = scope,
        logger = logger,
        subscribedTopics = listOf(
            PREGAME_WIPE_REQUEST_CHANNEL,
            PREPARE_GAME_REQUEST_CHANNEL,
            ADD_PLAYER_REQUEST_CHANNEL,
            RedisPaths.VOICE_SQUADS,
            RedisPaths.CANCEL_TRIGGER_REQUEST, RedisPaths.MATCH_CONTROL, RedisPaths.EDIT_REQUEST,
            EDIT_STOP_REQUEST_CHANNEL,
            RedisPaths.REPORT_RECORDING_CAPTURE_REQUEST,
            RedisPaths.REPORT_RECORDING_MARK_REQUEST,
            RedisPaths.REPORT_RECORDING_EXPORT_REQUEST,
        ),
    ),
): NetworkConnector {
    override val events = Channel<EventServerCommand>()
    private val stateLock = Any()
    private val revision = java.util.concurrent.atomic.AtomicLong()
    private val checkpoints = Channel<Pair<Long, GameServerState>>(Channel.CONFLATED)

    init {
        scope.launch {
            for ((number, snapshot) in checkpoints) {
                runCatching {
                    val text = json.encodeToString(snapshot)
                    synchronized(stateLock) {
                        if (number == revision.get()) channel.set(SERVER_STATE_PATH, text)
                    }
                }.onFailure { logger.warn("Trigger checkpoint failed ({})", it.javaClass.simpleName) }
            }
        }
        scope.launch {
            for (message in channel.messages) {
                try {
                    when (message.topic) {
                        PREGAME_WIPE_REQUEST_CHANNEL -> {
                            val request = json.decodeFromString<PregameWipeRequest>(message.payload)
                            events.send(EventServerCommand.WipeRequest(request))
                        }
                        PREPARE_GAME_REQUEST_CHANNEL -> {
                            val request = json.decodeFromString<PrepareGameRequest>(message.payload)
                            events.send(EventServerCommand.PrepareGame(request))
                        }
                        RedisPaths.CANCEL_TRIGGER_REQUEST, RedisPaths.MATCH_CONTROL -> {
                            val request = json.decodeFromString<CancelTriggerRequest>(message.payload)
                            events.send(EventServerCommand.CancelTrigger(request))
                        }
                        ADD_PLAYER_REQUEST_CHANNEL -> {
                            val request = json.decodeFromString<AddPlayerRequest>(message.payload)
                            events.send(EventServerCommand.AddPlayer(request))
                        }
                        RedisPaths.VOICE_SQUADS -> {
                            val snapshot = json.decodeFromString<VoiceSquads>(message.payload)
                            events.send(EventServerCommand.UpdateVoiceSquads(snapshot))
                        }
                        EDIT_STOP_REQUEST_CHANNEL, RedisPaths.EDIT_REQUEST -> {
                            val request = json.decodeFromString<EditStopRequest>(message.payload)
                            events.send(EventServerCommand.EditStop(request))
                        }
                        RedisPaths.REPORT_RECORDING_CAPTURE_REQUEST -> {
                            val request = json.decodeFromString<ReportRecordingRequest>(message.payload)
                            if (request.lookup) events.send(EventServerCommand.LookupReportRecording(request))
                            else events.send(EventServerCommand.CaptureReportRecording(request))
                        }
                        RedisPaths.REPORT_RECORDING_MARK_REQUEST -> {
                            val request = json.decodeFromString<ReportRecordingRequest>(message.payload)
                            if (request.abandon) events.send(EventServerCommand.AbandonReportRecording(request))
                            else events.send(EventServerCommand.MarkReportRecording(request))
                        }
                        RedisPaths.REPORT_RECORDING_EXPORT_REQUEST -> {
                            val request = json.decodeFromString<ReportRecordingRequest>(message.payload)
                            events.send(EventServerCommand.ExportReportRecording(request))
                        }
                    }
                } catch (e: SerializationException) {
                    onSerializationError(e)
                } catch (e: Exception) {
                    logger.error("Error handling event-server message: ${e.message}", e)
                }
            }
        }
    }

    override fun publishCapabilities(capabilities: EventServerCapabilities) {
        runCatching { channel.set(EVENT_SERVER_CAPABILITIES_KEY, json.encodeToString(capabilities)) }
            .onFailure { logger.warn("Could not publish server status ({})", it.javaClass.simpleName) }
    }

    override fun respondWipe(success: Boolean, message: String?, matchId: String?) {
        val response = PregameWipeResponse(
            success = success,
            message = message,
        )
        val responseText = json.encodeToString(response)
        if (matchId != null) channel.publish(RedisPaths.reply(PREGAME_WIPE_RESPONSE_CHANNEL, matchId), responseText)
        channel.publish(PREGAME_WIPE_RESPONSE_CHANNEL, responseText)
    }

    override fun respondWipeCompleted(matchId: String?) {
        respondWipe(success = true, message = null, matchId = matchId)
    }

    override fun respondGamePrepared(success: Boolean, message: String?, ongoingGame: OngoingGame?, matchId: String?) {
        val response = PrepareGameResponse(success = success, message = message, game = ongoingGame)
        val responseText = json.encodeToString(response)
        if (matchId != null) channel.publish(RedisPaths.reply(PREPARE_GAME_RESPONSE_CHANNEL, matchId), responseText)
        channel.publish(PREPARE_GAME_RESPONSE_CHANNEL, responseText)
    }

    override fun respondCancelTrigger(requestId: String, success: Boolean, message: String?) {
        val response = CancelTriggerResponse(success, message)
        channel.publish(RedisPaths.reply(RedisPaths.CANCEL_TRIGGER_RESPONSE, requestId), json.encodeToString(response))
    }

    override fun respondAddPlayer(success: Boolean, message: String?, requestId: String?) {
        val response = AddPlayerResponse(success = success, message = message)
        val responseText = json.encodeToString(response)
        scope.launch {
            runCatching { channel.publish(RedisPaths.reply(ADD_PLAYER_RESPONSE_CHANNEL, requestId), responseText) }
                .onFailure { logger.warn("Could not acknowledge player update ({})", it.javaClass.simpleName) }
        }
    }

    override fun respondEditStopped(success: Boolean, message: String?) {
        val response = EditStopResponse(success = success, message = message)
        val responseText = json.encodeToString(response)
        channel.publish(EDIT_STOP_RESPONSE_CHANNEL, responseText)
    }

    override fun respondEdit(response: EditStopResponse, durable: Boolean) {
        val payload = json.encodeToString(response)
        if (durable) channel.set(RedisPaths.LAST_EDIT, payload)
        channel.publish(RedisPaths.reply(RedisPaths.EDIT_RESPONSE, response.requestId), payload)
    }

    override fun respondGameFinished(wonTeam: SvoTeam?, ongoingGame: OngoingGame) {
        val response = GameFinishedResponse(
            winner = wonTeam,
            game = ongoingGame,
        )
        val responseText = json.encodeToString(response)
        runCatching { channel.publish(GAME_FINISHED_CHANNEL, responseText) }
            .onFailure { logger.warn("Could not publish end of match {} ({})", ongoingGame.gameId, it.javaClass.simpleName) }
    }

    override fun respondReportRecordingCapture(response: ReportRecordingResponse) {
        channel.publish(
            RedisPaths.reply(RedisPaths.REPORT_RECORDING_CAPTURE_RESPONSE, response.requestId),
            json.encodeToString(response),
        )
    }

    override fun respondReportRecordingMark(response: ReportRecordingResponse) {
        channel.publish(
            RedisPaths.reply(RedisPaths.REPORT_RECORDING_MARK_RESPONSE, response.requestId),
            json.encodeToString(response),
        )
    }

    override fun respondReportRecordingExport(response: ReportRecordingResponse) {
        channel.publish(
            RedisPaths.reply(RedisPaths.REPORT_RECORDING_EXPORT_RESPONSE, response.requestId),
            json.encodeToString(response),
        )
    }

    override fun saveRoster(state: GameServerState.InGame, request: AddPlayerRequest?) {
        // Reserve the revision on the server thread. A queued write must never restore an
        // earlier roster after a second edit, an automatic checkpoint, or the end of a game.
        val text = json.encodeToString<GameServerState>(state)
        val number = revision.incrementAndGet()
        scope.launch {
            writeTriggerState(number) { channel.set(SERVER_STATE_PATH, text) }
            if (request != null) {
                respondAddPlayer(true, null, request.requestId)
            } else {
                // This hint is advisory. Velocity also reads the snapshot after a reconnect.
                runCatching { channel.publish(RedisPaths.TRIGGER_ROSTER_CHANGED, state.game.gameId.toString()) }
                    .onFailure { logger.warn("Could not signal roster update ({})", it.javaClass.simpleName) }
            }
        }
    }

    override fun close() {
        checkpoints.close()
        channel.close()
    }

    // Periodic saves can be coalesced. Roster edits above have individual proxy responses.
    override fun checkpoint(state: GameServerState.InGame) {
        checkpoints.trySend(revision.incrementAndGet() to state)
    }

    override fun clearState(previous: GameServerState.InGame?) {
        val game = previous?.game?.takeIf { it.result != null }
        val completed = game?.let {
            json.encodeToString(GameFinishedResponse(null, it, System.currentTimeMillis() + config.resultDelaySeconds * 1000L))
        }
        val number = revision.incrementAndGet()
        if (completed == null) {
            synchronized(stateLock) { channel.delete(SERVER_STATE_PATH) }
        } else writeTriggerState(number) {
            channel.complete(SERVER_STATE_PATH, RedisPaths.LAST_TRIGGER_RESULT, completed)
        }
    }

    /** Only the newest state may be retried. Never let a delayed write replace a new game. */
    private fun writeTriggerState(number: Long, write: () -> Unit) {
        fun attempt() = runCatching {
            synchronized(stateLock) {
                if (number == revision.get()) write()
            }
        }
        val result = attempt()
        if (result.isSuccess) return
        logger.warn("Retrying trigger state {} ({})", number, result.exceptionOrNull()?.javaClass?.simpleName)
        scope.launch {
            while (isActive && revision.get() == number) {
                delay(config.stateRetryMs)
                if (attempt().isSuccess) return@launch
            }
        }
    }

    fun onSerializationError(e: Throwable) {
        logger.error("Redis serialization error: ${e.message}", e)
    }

    override fun storeState(
        state: GameServerState,
    ) {
        val stateText = json.encodeToString(state)
        val number = revision.incrementAndGet()
        if (state is GameServerState.InGame && state.game.modeId == GameModeIds.TRIGGER) {
            writeTriggerState(number) { channel.set(SERVER_STATE_PATH, stateText) }
        } else synchronized(stateLock) { channel.set(SERVER_STATE_PATH, stateText) }
    }

    // Called only during ServerStarted, before the match loop and command router.
    // A successful subscription does not guarantee that the first pooled GET will work.
    // Never resume as Idle on a transport error or retry a state-changing operation here.
    private fun readStartupState(): String? {
        for (delayMillis in config.stateStartupRetryMs) {
            try {
                return channel.get(SERVER_STATE_PATH)
            } catch (_: JedisConnectionException) {
                logger.warn("Cannot read match state on startup. Retrying in {} ms", delayMillis)
                Thread.sleep(delayMillis)
            }
        }
        return channel.get(SERVER_STATE_PATH)
    }

    override fun loadStateOrNull(): GameServerState {
        val stateText = readStartupState() ?: return GameServerState.Idle
        return try {
            json.decodeFromString<GameServerState>(stateText)
        } catch (e: SerializationException) {
            onSerializationError(e)
            GameServerState.Idle
        }
    }

    companion object {
        const val PREGAME_WIPE_REQUEST_CHANNEL = RedisPaths.PREGAME_WIPE_REQUEST_CHANNEL
        const val PREGAME_WIPE_RESPONSE_CHANNEL = RedisPaths.PREGAME_WIPE_RESPONSE_CHANNEL
        const val PREPARE_GAME_REQUEST_CHANNEL = RedisPaths.PREPARE_GAME_REQUEST_CHANNEL
        const val PREPARE_GAME_RESPONSE_CHANNEL = RedisPaths.PREPARE_GAME_RESPONSE_CHANNEL
        const val ADD_PLAYER_REQUEST_CHANNEL = RedisPaths.ADD_PLAYER_REQUEST_CHANNEL
        const val ADD_PLAYER_RESPONSE_CHANNEL = RedisPaths.ADD_PLAYER_RESPONSE_CHANNEL
        const val EDIT_STOP_REQUEST_CHANNEL = RedisPaths.EDIT_STOP_REQUEST_CHANNEL
        const val EDIT_STOP_RESPONSE_CHANNEL = RedisPaths.EDIT_STOP_RESPONSE_CHANNEL
        const val GAME_FINISHED_CHANNEL = RedisPaths.GAME_FINISHED_CHANNEL
        const val SERVER_STATE_PATH = RedisPaths.SERVER_STATE_PATH
        const val EVENT_SERVER_CAPABILITIES_KEY = RedisPaths.EVENT_SERVER_CAPABILITIES_KEY
    }
}

