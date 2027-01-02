package dev.svocraft.test

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.shared.models.report.ReportRecorderAccess
import ru.lavafrai.svogame.shared.models.report.ReportRecordingCapture
import ru.lavafrai.svogame.shared.models.report.ReportRecordingRequest
import ru.lavafrai.svogame.shared.models.report.ReportRecordingResponse
import ru.lavafrai.svogame.shared.models.report.ReportRecordingSession
import ru.lavafrai.svogame.shared.models.report.ReportRecordingStatus
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.velocity.connector.channel.ChannelMessage
import ru.lavafrai.svogame.velocity.connector.channel.MessageChannel
import ru.lavafrai.svogame.velocity.report.RedisReportRecordingClient
import ru.lavafrai.svogame.velocity.report.ReportReplayMarkerResult
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration

private val syntheticRecordingId: UUID = UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff")
private val recordingJson = Json { encodeDefaults = true; explicitNulls = true }

private fun captureRequest(
    reportId: UUID = syntheticReportId,
    matchId: UUID = syntheticMatchId,
) = ReportRecordingRequest(
    requestId = reportId.toString(),
    reportId = reportId.toString(),
    matchId = matchId.toString(),
    submittedAt = "2027-01-01T12:00:00.123456Z",
)

private fun markRequest(request: ReportRecordingRequest, tick: Long = 100L) = request.copy(
    submittedAt = null,
    recordingId = syntheticRecordingId.toString(),
    tick = tick,
)

private class FakeRecorderAccess : ReportRecorderAccess {
    val captures = CopyOnWriteArrayList<String>()
    val marks = CopyOnWriteArrayList<ReportRecordingCapture>()
    var tick = 100L
    private val marked = mutableSetOf<String>()

    override fun capture(reportId: String): ReportRecordingCapture {
        captures += reportId
        return ReportRecordingCapture(reportId, syntheticRecordingId, tick)
    }

    override fun mark(capture: ReportRecordingCapture): ReportRecordingStatus {
        marks += capture
        val reportId = capture.handle as String
        return if (marked.add(reportId)) ReportRecordingStatus.MARKED
        else ReportRecordingStatus.ALREADY_MARKED
    }

    override fun output(capture: ReportRecordingCapture): CompletableFuture<*> =
        CompletableFuture.completedFuture(null)
}

private data class RecordingChannelCall(
    val requestTopic: String,
    val responseTopic: String,
    val payload: String,
    val timeout: Duration,
)

private class FakeRecordingChannel(
    private val handler: (RecordingChannelCall, Int) -> String?,
) : MessageChannel {
    override val messages = Channel<ChannelMessage>(Channel.UNLIMITED)
    val calls = CopyOnWriteArrayList<RecordingChannelCall>()

    override fun publish(topic: String, payload: String) = Unit
    override fun get(key: String): String? = null

    override suspend fun requestResponse(
        requestTopic: String,
        responseTopic: String,
        payload: String,
        timeout: Duration,
    ): String? {
        val call = RecordingChannelCall(requestTopic, responseTopic, payload, timeout)
        calls += call
        return handler(call, calls.size)
    }
}

private fun recordingClient(channel: MessageChannel) = RedisReportRecordingClient(
    syntheticConfig("http://127.0.0.1"),
    recordingJson,
    channel,
    attempts = 2,
)

internal fun testReportRecordingIntegration() {
    sessionCaptureMarkAndMatchIsolation()
    redisRetryAndResponseValidation()
    lostCaptureResponseKeepsOriginalTick()
    println("PASS recording capture/mark, match isolation, Redis retries and lost responses")
}

private fun sessionCaptureMarkAndMatchIsolation() {
    val session = ReportRecordingSession(clock = { Instant.parse("2027-01-01T12:00:00.123456Z") })
    val recorder = FakeRecorderAccess()
    val request = captureRequest()
    check(session.capture(request).status == ReportRecordingStatus.UNAVAILABLE)
    session.start("match-$syntheticMatchId", recorder)

    val captured = session.capture(request)
    check(captured.status == ReportRecordingStatus.CAPTURED)
    check(captured.recordingId == syntheticRecordingId.toString() && captured.tick == 100L)
    check(recorder.captures.size == 1 && recorder.marks.isEmpty()) // Capture itself never writes a marker.
    recorder.tick = 999L
    val repeated = session.capture(request)
    check(repeated.status == ReportRecordingStatus.CAPTURED && repeated.tick == 100L)
    check(recorder.captures.size == 1)

    val wrongTick = session.mark(markRequest(request, tick = 999L))
    check(wrongTick.status == ReportRecordingStatus.REJECTED && recorder.marks.isEmpty())
    val marked = session.mark(markRequest(request))
    check(marked.status == ReportRecordingStatus.MARKED && recorder.marks.size == 1)
    check(session.mark(markRequest(request)).status == ReportRecordingStatus.ALREADY_MARKED)

    session.stop()
    check(session.capture(request).let { it.status == ReportRecordingStatus.CAPTURED && it.tick == 100L })
    check(session.mark(markRequest(request)).status == ReportRecordingStatus.SOURCE_CLOSED)

    val otherMatch = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
    val nextRecorder = FakeRecorderAccess()
    session.start("match-$otherMatch", nextRecorder)
    check(session.mark(markRequest(request)).status == ReportRecordingStatus.SOURCE_CLOSED)
    check(nextRecorder.marks.isEmpty() && nextRecorder.captures.isEmpty()) // Never touch the next recorder.
    check(session.capture(request).let { it.status == ReportRecordingStatus.CAPTURED && it.tick == 100L })
    check(session.lookup(request.copy(lookup = true)).let { it.status == ReportRecordingStatus.CAPTURED && it.tick == 100L })
    check(nextRecorder.captures.isEmpty()) // Lookup is read-only and cannot capture a late tick.

    val invalid = request.copy(submittedAt = "not-a-time")
    check(session.capture(invalid).status == ReportRecordingStatus.REJECTED)
    check(session.capture(request.copy(reportId = "NOT-UUID")).status == ReportRecordingStatus.REJECTED)
}

private fun redisRetryAndResponseValidation() {
    val report = syntheticReport().copy(recordingId = syntheticRecordingId.toString(), recordingTick = 100L)
    val channel = FakeRecordingChannel { call, attempt ->
        val request = recordingJson.decodeFromString(ReportRecordingRequest.serializer(), call.payload)
        if (attempt == 1 || attempt == 3) null
        else recordingJson.encodeToString(
            ReportRecordingResponse(
                request.requestId,
                request.reportId,
                request.matchId,
                if (call.requestTopic == RedisPaths.REPORT_RECORDING_CAPTURE_REQUEST) {
                    ReportRecordingStatus.CAPTURED
                } else ReportRecordingStatus.MARKED,
                syntheticRecordingId.toString(),
                100L,
            )
        )
    }
    val client = recordingClient(channel)
    val position = runBlocking { client.capture(syntheticMatchId, syntheticReportId, report.submittedAt) }
    check(position?.recordingId == syntheticRecordingId.toString() && position.tick == 100L)
    check(channel.calls.size == 2 && channel.calls[0].payload == channel.calls[1].payload)
    check(channel.calls[0].responseTopic == channel.calls[1].responseTopic)
    val captureRequest = recordingJson.decodeFromString(
        ReportRecordingRequest.serializer(), channel.calls.first().payload,
    )
    check(captureRequest.submittedAt == "2027-01-01T12:00:00.123456Z")
    check(captureRequest.requestId == syntheticReportId.toString())

    val marked = runBlocking { client.confirmAccepted(report) }
    check(marked == ReportReplayMarkerResult.CONFIRMED) { marked }
    check(channel.calls.size == 4)
    check(channel.calls[2].payload == channel.calls[3].payload)
    val markRequest = recordingJson.decodeFromString(
        ReportRecordingRequest.serializer(), channel.calls[2].payload,
    )
    check(markRequest.recordingId == syntheticRecordingId.toString() && markRequest.tick == 100L)

    val wrongChannel = FakeRecordingChannel { call, _ ->
        val request = recordingJson.decodeFromString(ReportRecordingRequest.serializer(), call.payload)
        recordingJson.encodeToString(request.let {
            ReportRecordingResponse(
                it.requestId,
                it.reportId,
                syntheticMatchId.toString().replace('a', 'b'),
                ReportRecordingStatus.MARKED,
                syntheticRecordingId.toString(),
                100L,
            )
        })
    }
    check(runBlocking { recordingClient(wrongChannel).confirmAccepted(report) } ==
        ReportReplayMarkerResult.REJECTED)

    val wrongRecordingChannel = FakeRecordingChannel { call, _ ->
        val request = recordingJson.decodeFromString(ReportRecordingRequest.serializer(), call.payload)
        recordingJson.encodeToString(
            ReportRecordingResponse(
                request.requestId,
                request.reportId,
                request.matchId,
                ReportRecordingStatus.MARKED,
                UUID(0L, 999L).toString(),
                100L,
            )
        )
    }
    check(runBlocking { recordingClient(wrongRecordingChannel).confirmAccepted(report) } ==
        ReportReplayMarkerResult.REJECTED)

    val closedChannel = FakeRecordingChannel { call, _ ->
        val request = recordingJson.decodeFromString(ReportRecordingRequest.serializer(), call.payload)
        recordingJson.encodeToString(
            ReportRecordingResponse(
                request.requestId,
                request.reportId,
                request.matchId,
                ReportRecordingStatus.SOURCE_CLOSED,
                syntheticRecordingId.toString(),
                100L,
            )
        )
    }
    check(runBlocking { recordingClient(closedChannel).confirmAccepted(report) } ==
        ReportReplayMarkerResult.SOURCE_CLOSED)
}

private fun lostCaptureResponseKeepsOriginalTick() {
    val session = ReportRecordingSession(clock = { Instant.parse("2027-01-01T12:00:00.123456Z") })
    val recorder = FakeRecorderAccess()
    session.start("match-$syntheticMatchId", recorder)
    val channel = FakeRecordingChannel { call, attempt ->
        val request = recordingJson.decodeFromString(ReportRecordingRequest.serializer(), call.payload)
        val response = if (call.requestTopic == RedisPaths.REPORT_RECORDING_CAPTURE_REQUEST) {
            session.capture(request)
        } else {
            session.mark(request)
        }
        if (attempt == 1) null else recordingJson.encodeToString(response)
    }
    val client = recordingClient(channel)
    val report = syntheticReport()
    val position = runBlocking { client.capture(syntheticMatchId, syntheticReportId, report.submittedAt) }
    check(position?.tick == 100L && position.recordingId == syntheticRecordingId.toString())
    check(recorder.captures.size == 1) { recorder.captures }
    check(channel.calls.size == 2 && channel.calls[0].payload == channel.calls[1].payload)

    val accepted = report.copy(
        recordingId = position.recordingId,
        recordingTick = position.tick,
    )
    check(runBlocking { client.confirmAccepted(accepted) } == ReportReplayMarkerResult.CONFIRMED)
    check(recorder.marks.size == 1)
    check(runBlocking { client.confirmAccepted(accepted) } == ReportReplayMarkerResult.CONFIRMED)
    check(recorder.marks.size == 2) // Neoplay itself makes the repeated mark idempotent (ALREADY_MARKED).
}
