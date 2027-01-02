package dev.svocraft.test

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.lavafrai.svogame.shared.models.configs.SvoVelocityConfig
import ru.lavafrai.svogame.velocity.report.ReportAcceptanceListener
import ru.lavafrai.svogame.velocity.report.ReportCheckResult
import ru.lavafrai.svogame.velocity.report.ReportCheckRole
import ru.lavafrai.svogame.velocity.report.ReportCheckStatus
import ru.lavafrai.svogame.velocity.report.ReportDeliveryError
import ru.lavafrai.svogame.velocity.report.ReportDeliveryResult
import ru.lavafrai.svogame.velocity.report.PunishmentReceipt
import ru.lavafrai.svogame.velocity.report.ReportHttpClient
import ru.lavafrai.svogame.velocity.report.ReportIdGenerator
import ru.lavafrai.svogame.velocity.report.ReportOutcome
import ru.lavafrai.svogame.velocity.report.ReportRejectionStatus
import ru.lavafrai.svogame.velocity.report.ReportRetryPolicy
import ru.lavafrai.svogame.velocity.report.ReportService
import ru.lavafrai.svogame.velocity.report.ReportUpdateResult
import ru.lavafrai.svogame.velocity.report.ReportSubmission
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.time.Instant
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

internal data class RecordedReportRequest(
    val method: String,
    val path: String,
    val body: String,
    val bodyBytes: ByteArray,
    val authorization: String?,
    val headers: Map<String, String>,
)

internal data class StubReportReply(
    val status: Int,
    val body: String = "",
    val closeWithoutResponse: Boolean = false,
)

internal class LocalReportServer(
    private val handler: (RecordedReportRequest, Int) -> StubReportReply,
) : AutoCloseable {
    val requests = CopyOnWriteArrayList<RecordedReportRequest>()
    val errors = CopyOnWriteArrayList<Throwable>()
    private val executor = Executors.newCachedThreadPool()
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    @Volatile private var running = true
    val url: String get() = "http://127.0.0.1:${server.localPort}"
    private val acceptThread = thread(isDaemon = true, name = "synthetic-report-http") {
        while (running) {
            try {
                val socket = server.accept()
                executor.execute { handle(socket) }
            } catch (_: SocketException) {
                if (running) errors += IllegalStateException("Synthetic HTTP accept failed")
            }
        }
    }

    private fun handle(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = 2_000
                val input = BufferedInputStream(client.getInputStream())
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(' ')
                check(parts.size == 3) { "Invalid synthetic HTTP request line" }
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) headers[line.substring(0, colon).lowercase()] = line.substring(colon + 1).trim()
                }
                val length = headers["content-length"]?.toInt() ?: 0
                val bodyBytes = input.readNBytes(length)
                check(bodyBytes.size == length) { "Truncated synthetic HTTP body" }
                val request = RecordedReportRequest(
                    method = parts[0],
                    path = parts[1],
                    body = bodyBytes.toString(Charsets.UTF_8),
                    bodyBytes = bodyBytes,
                    authorization = headers["authorization"],
                    headers = headers,
                )
                requests += request
                val reply = handler(request, requests.size)
                if (reply.closeWithoutResponse) return
                val responseBody = reply.body.toByteArray(Charsets.UTF_8)
                val header = "HTTP/1.1 ${reply.status} Synthetic\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${responseBody.size}\r\n" +
                    "Connection: close\r\n\r\n"
                val output = client.getOutputStream()
                output.write(header.toByteArray(Charsets.ISO_8859_1))
                output.write(responseBody)
                output.flush()
            } catch (error: Throwable) {
                errors += error
                runCatching {
                    val output = client.getOutputStream()
                    output.write("HTTP/1.1 500 Synthetic\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        .toByteArray(Charsets.ISO_8859_1))
                    output.flush()
                }
            }
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val output = ByteArrayOutputStream()
        while (true) {
            val next = input.read()
            if (next < 0) return if (output.size() == 0) null else output.toString(Charsets.ISO_8859_1.name())
            if (next == '\n'.code) return output.toString(Charsets.ISO_8859_1.name()).removeSuffix("\r")
            output.write(next)
        }
    }

    override fun close() {
        running = false
        server.close()
        acceptThread.join(2_000L)
        executor.shutdownNow()
        executor.awaitTermination(5L, TimeUnit.SECONDS)
    }
}

internal fun httpClient(server: LocalReportServer) = ReportHttpClient(
    syntheticConfig(server.url),
    retryPolicy = ReportRetryPolicy(attempts = 3, initialDelayMillis = 1L),
)

internal fun testReportHttpClient() {
    punishmentTransport()
    exactJsonAndReceipt()
    nullTickAndMissingConfiguration()
    wireLimits()
    temporaryFailureAndLostResponse()
    permanentAndInvalidResponses()
    deliveryUpdateContract()
    concurrentServiceUsesOneSavedReport()
    println("PASS report HTTP JSON, auth, retries, lost response, invalid replies and concurrent limits")
}

private fun punishmentTransport() = runBlocking {
    val id = UUID.randomUUID()
    val player = UUID.randomUUID()
    val job = """{"id":"$id","reportId":"$id","playerUuid":"$player","action":"warn","duration":"1d","reason":"Проверка"}"""
    var executions = 0
    LocalReportServer { request, attempt ->
        check(request.authorization == "Bearer synthetic-token")
        when (attempt) {
            1, 4 -> {
                check(request.method == "POST" && request.path == "/api/reports/punishments/claim")
                if (attempt == 1) StubReportReply(200, job) else StubReportReply(204)
            }
            else -> {
                check(request.method == "PUT" && request.path == "/api/reports/punishments/$id/result")
                val result = Json.parseToJsonElement(request.body).jsonObject
                check(result["status"]?.jsonPrimitive?.content == "APPLIED")
                check(result["punishmentId"]?.jsonPrimitive?.content == "123")
                if (attempt == 2) StubReportReply(503) else StubReportReply(200, "{}")
            }
        }
    }.use { server ->
        val client = httpClient(server)
        check(client.processPunishment {
            check(it.playerUuid == player.toString() && it.reason == "Проверка" && it.action == "warn")
            executions++
            PunishmentReceipt("APPLIED", "123")
        })
        check(!client.processPunishment { error("Empty queue") })
        check(executions == 1 && server.requests.size == 4 && server.errors.isEmpty())
    }
    println("PASS punishment claim, empty queue, receipt retry without repeated punishment")
}

private fun exactJsonAndReceipt() {
    val report = syntheticReport()
    LocalReportServer { _, _ -> StubReportReply(200, savedResponseJson(report, syntheticReceipt(report))) }.use { server ->
        val result = runBlocking { httpClient(server).deliver(report) }
        check(result is ReportDeliveryResult.Stored) { result }
        val receipt = result.receipt
        check(receipt != null && receipt.reportId == report.reportId && receipt.checks.size == 2)
        val request = server.requests.single()
        check(request.method == "POST" && request.path == "/api/reports")
        check(request.authorization == "Bearer synthetic-token")
        val root = Json.parseToJsonElement(request.body).jsonObject
        check(root.keys == setOf(
            "reportId", "matchId", "reporter", "reported", "map", "mode", "reason", "submittedAt", "recordTick",
        )) { root }
        check(root.getValue("reportId").jsonPrimitive.content == report.reportId.toString())
        check(root.getValue("matchId").jsonPrimitive.content == report.matchId.toString())
        check(root.getValue("submittedAt").jsonPrimitive.content == "2027-01-01T12:00:00.123456Z")
        check(root.getValue("recordTick").jsonPrimitive.content == "10020")
        check(root.getValue("map").jsonPrimitive.content == "synthetic-arena")
        check(root.getValue("mode").jsonPrimitive.content == "synthetic-duel")
        val reporter = root.getValue("reporter").jsonObject
        val reported = root.getValue("reported").jsonObject
        check(reporter.keys == setOf("uuid", "name", "team"))
        check(reported.keys == setOf("uuid", "name", "team"))
        check(reporter.getValue("team").jsonPrimitive.content == "red")
        check(reported.getValue("team").jsonPrimitive.content == "blue")
        check("teamName" !in request.body && "recordingId" !in request.body)
        check(server.errors.isEmpty()) { server.errors }
    }
}

private fun nullTickAndMissingConfiguration() {
    val report = syntheticReport(recordTick = null)
    LocalReportServer { _, _ -> StubReportReply(200, savedResponseJson(report, syntheticReceipt(report))) }.use { server ->
        val result = runBlocking { httpClient(server).deliver(report) }
        check(result is ReportDeliveryResult.Stored)
        val root = Json.parseToJsonElement(server.requests.single().body).jsonObject
        check(root.getValue("recordTick") == JsonNull)
    }
    val unavailable = ReportHttpClient(VelocityConfigHolder(SvoVelocityConfig()))
    val result = runBlocking { unavailable.deliver(syntheticReport()) }
    check(result == ReportDeliveryResult.Failed(ReportDeliveryError.UNAVAILABLE)) { result }
}

private fun wireLimits() {
    val valid = syntheticReport().copy(reason = "я".repeat(2_000)) // Exactly 4000 UTF-8 bytes.
    LocalReportServer { _, _ -> StubReportReply(200, savedResponseJson(valid, syntheticReceipt(valid))) }.use { server ->
        val result = runBlocking { httpClient(server).deliver(valid) }
        check(result is ReportDeliveryResult.Stored) { result }
        check(server.requests.size == 1)
    }
    val tooLong = valid.copy(reason = "я".repeat(2_001))
    LocalReportServer { _, _ -> StubReportReply(200, savedResponseJson(tooLong, syntheticReceipt(tooLong))) }.use { server ->
        val result = runBlocking { httpClient(server).deliver(tooLong) }
        check(result == ReportDeliveryResult.Failed(ReportDeliveryError.REJECTED)) { result }
        check(server.requests.isEmpty())
    }
    val longMap = valid.copy(mapId = "m".repeat(129))
    LocalReportServer { _, _ -> StubReportReply(200) }.use { server ->
        val result = runBlocking { httpClient(server).deliver(longMap) }
        check(result == ReportDeliveryResult.Failed(ReportDeliveryError.REJECTED))
        check(server.requests.isEmpty())
    }
    check(runCatching { syntheticReport(recordTick = -1L) }.isFailure)
    check(runCatching {
        syntheticReport(submittedAt = Instant.parse("2027-01-01T12:00:00.123456789Z"))
    }.isFailure)
}

private fun temporaryFailureAndLostResponse() {
    val report = syntheticReport()
    LocalReportServer { _, attempt ->
        if (attempt == 1) {
            Thread.sleep(20L)
            StubReportReply(500, "synthetic temporary failure")
        } else StubReportReply(200, savedResponseJson(report, syntheticReceipt(report)))
    }.use { server ->
        val result = runBlocking { httpClient(server).deliver(report) }
        check(result is ReportDeliveryResult.Stored) { result }
        check(server.requests.size == 2)
        check(server.requests[0].body == server.requests[1].body)
        check(server.requests[0].authorization == server.requests[1].authorization)
    }

    val savedBodies = CopyOnWriteArrayList<String>()
    LocalReportServer { request, attempt ->
        if (attempt == 1) {
            savedBodies += request.body // The stand commits, then deliberately loses the first response.
            StubReportReply(0, closeWithoutResponse = true)
        } else StubReportReply(200, savedResponseJson(report, syntheticReceipt(report)))
    }.use { server ->
        val result = runBlocking { httpClient(server).deliver(report) }
        check(result is ReportDeliveryResult.Stored) { result }
        check(savedBodies.size == 1)
        check(server.requests.size == 2)
        check(server.requests[0].body == savedBodies.single())
        check(server.requests[1].body == savedBodies.single())
        val root = Json.parseToJsonElement(savedBodies.single()).jsonObject
        check(root.getValue("reportId").jsonPrimitive.content == report.reportId.toString())
        check(root.getValue("submittedAt").jsonPrimitive.content == report.submittedAt.toString())
        check(root.getValue("recordTick").jsonPrimitive.content == report.recordingTick.toString())
    }
}

private fun permanentAndInvalidResponses() {
    val report = syntheticReport()
    for (status in listOf(400, 401, 403, 404, 409)) {
        LocalReportServer { _, _ -> StubReportReply(status, "synthetic refusal") }.use { server ->
            val result = runBlocking { httpClient(server).deliver(report) }
            check(result == ReportDeliveryResult.Failed(ReportDeliveryError.REJECTED)) { "HTTP $status: $result" }
            check(server.requests.size == 1) { "HTTP $status must not be retried" }
        }
    }
    LocalReportServer { _, _ -> StubReportReply(200, "{not-json") }.use { server ->
        val result = runBlocking { httpClient(server).deliver(report) }
        check(result == ReportDeliveryResult.Failed(ReportDeliveryError.UNDETERMINED)) { result }
    }
    val other = syntheticReport(reportId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc"))
    LocalReportServer { _, _ ->
        StubReportReply(200, savedResponseJson(other, syntheticReceipt(other)))
    }.use { server ->
        val result = runBlocking { httpClient(server).deliver(report) }
        check(result == ReportDeliveryResult.Failed(ReportDeliveryError.UNDETERMINED)) { result }
        check(server.requests.size == 1)
    }
    LocalReportServer { _, _ -> StubReportReply(503) }.use { server ->
        val result = runBlocking { httpClient(server).deliver(report) }
        check(result == ReportDeliveryResult.Failed(ReportDeliveryError.UNDETERMINED)) { result }
        check(server.requests.size == 3)
        check(server.requests.all { it.body == server.requests.first().body })
    }
}

private fun deliveryUpdateContract() {
    val report = syntheticReport()
    val accepted = ReportCheckResult(ReportCheckStatus.ACCEPTED, syntheticReporterCheckId)
    LocalReportServer { _, attempt ->
        if (attempt == 1) StubReportReply(500)
        else StubReportReply(200, updateResponseJson(ReportCheckRole.REPORTER, syntheticReporterId, accepted))
    }.use { server ->
        val result = runBlocking {
            httpClient(server).updateDelivery(
                report.reportId, ReportCheckRole.REPORTER, syntheticReporterId, accepted,
            )
        }
        check(result == ReportUpdateResult.SAVED) { result }
        check(server.requests.size == 2)
        check(server.requests[0].body == server.requests[1].body)
        val request = server.requests.first()
        check(request.method == "PUT")
        check(request.path == "/api/reports/${report.reportId}/checks/reporter/delivery")
        val root = Json.parseToJsonElement(request.body).jsonObject
        check(root.keys == setOf("status", "checkId", "failureReason"))
        check(root.getValue("status").jsonPrimitive.content == "ACCEPTED")
        check(root.getValue("checkId").jsonPrimitive.content == syntheticReporterCheckId.toString())
        check(root.getValue("failureReason") == JsonNull)
    }

    val busy = ReportCheckResult(ReportCheckStatus.BUSY)
    LocalReportServer { _, _ ->
        StubReportReply(200, updateResponseJson(ReportCheckRole.REPORTED, syntheticReportedId, busy))
    }.use { server ->
        val result = runBlocking {
            httpClient(server).updateDelivery(
                report.reportId, ReportCheckRole.REPORTED, syntheticReportedId, busy,
            )
        }
        check(result == ReportUpdateResult.SAVED)
        val root = Json.parseToJsonElement(server.requests.single().body).jsonObject
        check(root.getValue("checkId") == JsonNull && root.getValue("failureReason") == JsonNull)
    }

    val postId = ReportCheckResult(
        ReportCheckStatus.SEND_FAILED,
        syntheticReporterCheckId,
        "synthetic send failure",
    )
    LocalReportServer { request, attempt ->
        if (attempt == 1) StubReportReply(0, closeWithoutResponse = true)
        else StubReportReply(200, updateResponseJson(ReportCheckRole.REPORTER, syntheticReporterId, postId))
    }.use { server ->
        val result = runBlocking {
            httpClient(server).updateDelivery(
                report.reportId, ReportCheckRole.REPORTER, syntheticReporterId, postId,
            )
        }
        check(result == ReportUpdateResult.SAVED) { result }
        check(server.requests.size == 2)
        check(server.requests[0].body == server.requests[1].body)
        val root = Json.parseToJsonElement(server.requests.first().body).jsonObject
        check(root.getValue("checkId").jsonPrimitive.content == syntheticReporterCheckId.toString())
        check(root.getValue("failureReason").jsonPrimitive.content == "synthetic send failure")
    }

    LocalReportServer { _, _ -> StubReportReply(409) }.use { server ->
        val result = runBlocking {
            httpClient(server).updateDelivery(
                report.reportId, ReportCheckRole.REPORTER, syntheticReporterId, accepted,
            )
        }
        check(result == ReportUpdateResult.CONFLICT && server.requests.size == 1)
    }
    LocalReportServer { _, _ -> StubReportReply(401) }.use { server ->
        val result = runBlocking {
            httpClient(server).updateDelivery(
                report.reportId, ReportCheckRole.REPORTER, syntheticReporterId, accepted,
            )
        }
        check(result == ReportUpdateResult.REJECTED && server.requests.size == 1)
    }
    val wrong = ReportCheckResult(ReportCheckStatus.ACCEPTED, syntheticReportedCheckId)
    LocalReportServer { _, _ ->
        StubReportReply(200, updateResponseJson(ReportCheckRole.REPORTER, syntheticReporterId, wrong))
    }.use { server ->
        val result = runBlocking {
            httpClient(server).updateDelivery(
                report.reportId, ReportCheckRole.REPORTER, syntheticReporterId, accepted,
            )
        }
        check(result == ReportUpdateResult.UNDETERMINED) { result }
        check(server.requests.size == 1)
    }
}

private fun concurrentServiceUsesOneSavedReport() {
    val f = ReportFixture(3)
    val expected = syntheticReport(
        matchId = f.view.game!!.gameId,
        recordTick = null,
        submittedAt = reportTestEpoch,
    ).copy(
        reporter = ru.lavafrai.svogame.velocity.report.ReportParticipant(
            f.players[0].uuid, f.players[0].username, "blue", "Синие",
        ),
        target = ru.lavafrai.svogame.velocity.report.ReportParticipant(
            f.players[1].uuid, f.players[1].username, "red", "Красные",
        ),
        mapId = "test_map",
        modeId = "trigger",
        reason = "synthetic reason",
    )
    LocalReportServer { _, _ ->
        StubReportReply(200, savedResponseJson(expected, syntheticReceipt(expected)))
    }.use { server ->
        val service = ReportService(
            matchView = { f.view },
            players = f.directory,
            roles = f.roles,
            delivery = httpClient(server),
            clock = f.clock,
            reportIds = ReportIdGenerator { syntheticReportId },
        )
        runBlocking {
            val jobs = (1..12).map {
                async(Dispatchers.Default) {
                    service.submit(f.players[0], f.players[1].username, "synthetic reason")
                }
            }
            val outcomes = jobs.awaitAll()
            check(outcomes.count { it is ReportOutcome.Accepted } == 1) { outcomes }
            check(outcomes.filterIsInstance<ReportOutcome.Rejected>()
                .all { it.status == ReportRejectionStatus.COOLDOWN }) { outcomes }
            val limited = service.submit(f.players[0], f.players[2].username, "synthetic reason")
            expectReportRejected(limited, ReportRejectionStatus.COOLDOWN)
        }
        check(server.requests.size == 1) { server.requests }
        check(f.roles.calls.get() == 1)
        check(server.errors.isEmpty()) { server.errors }
    }

    val notifications = AtomicInteger()
    val rejectedFixture = ReportFixture(3)
    LocalReportServer { _, _ -> StubReportReply(401) }.use { server ->
        val service = ReportService(
            matchView = { rejectedFixture.view },
            players = rejectedFixture.directory,
            roles = rejectedFixture.roles,
            delivery = httpClient(server),
            clock = rejectedFixture.clock,
            acceptanceListeners = listOf(ReportAcceptanceListener { _, _ -> notifications.incrementAndGet() }),
        )
        val outcome = runBlocking {
            service.submit(rejectedFixture.players[0], rejectedFixture.players[1].username, "synthetic reason")
        }
        expectReportRejected(outcome, ReportRejectionStatus.DELIVERY_NOT_SAVED)
        check(notifications.get() == 0)
        check(server.requests.size == 1)
    }
}
