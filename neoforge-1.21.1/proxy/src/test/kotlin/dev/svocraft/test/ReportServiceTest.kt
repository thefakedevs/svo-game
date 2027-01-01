package dev.svocraft.test

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import ru.lavafrai.svogame.shared.models.AABB
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import ru.lavafrai.svogame.shared.models.match.MatchRoster
import ru.lavafrai.svogame.shared.models.match.MatchSide
import ru.lavafrai.svogame.shared.models.match.ServerPhase
import ru.lavafrai.svogame.velocity.match.MatchView
import ru.lavafrai.svogame.velocity.report.ReportAcceptanceListener
import ru.lavafrai.svogame.velocity.report.ReportDelivery
import ru.lavafrai.svogame.velocity.report.ReportDeliveryError
import ru.lavafrai.svogame.velocity.report.ReportDeliveryResult
import ru.lavafrai.svogame.velocity.report.ReportIdGenerator
import ru.lavafrai.svogame.velocity.report.ReportOutcome
import ru.lavafrai.svogame.velocity.report.ReportPlayer
import ru.lavafrai.svogame.velocity.report.ReportPlayerDirectory
import ru.lavafrai.svogame.velocity.report.ReportRejectionStatus
import ru.lavafrai.svogame.velocity.report.ReportRoleChecker
import ru.lavafrai.svogame.velocity.report.ReportService
import ru.lavafrai.svogame.velocity.report.ReportSubmission
import ru.lavafrai.svogame.velocity.report.ReportClock
import ru.lavafrai.svogame.velocity.report.ReportRecordingPosition
import ru.lavafrai.svogame.velocity.report.ReportRecordingPositionProvider
import ru.lavafrai.svogame.velocity.report.UnavailableReportDelivery
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

internal val reportTestEpoch: Instant = Instant.parse("2027-01-01T00:00:00Z")

internal fun reportTestView(
    matchId: UUID,
    players: List<ReportPlayer>,
    spectators: Set<UUID> = emptySet(),
    includeTeams: Boolean = true,
): MatchView {
    val ids = players.map { PlayerId(it.uuid) }
    val spectatorIds = players.filter { it.uuid in spectators }.map { PlayerId(it.uuid) }
    val fighters = players.filter { it.uuid !in spectators }
    val sides = if (!includeTeams) emptyList() else listOf(
        MatchSide("blue", "Синие", fighters.take(1).map { PlayerId(it.uuid) }),
        MatchSide("red", "Красные", fighters.drop(1).map { PlayerId(it.uuid) }),
    )
    val roster = MatchRoster(sides, spectatorIds)
    val boot = MatchBootSpec(matchId, GameModeId("trigger"), MapId("test_map"), roster)
    val point = Coordinates("minecraft:overworld", 0, 0, 0)
    val box = AABB("minecraft:overworld", 0, 0, 0, 16, 16, 16)
    val map = MapInfoResult.Success(
        mapId = "test_map",
        archivePath = "test.zip",
        extractPath = "test",
        attackRespawn = point,
        defenseRespawn = point,
        attackRespawnZone = box,
        bounds = box,
    )
    val game = OngoingGame(
        gameId = matchId,
        modeId = GameModeId("trigger"),
        startTime = kotlinx.datetime.Instant.parse("2027-01-01T00:00:00Z"),
        expectedPreparationsEnd = kotlinx.datetime.Instant.parse("2027-01-01T00:01:00Z"),
        expectedEnd = kotlinx.datetime.Instant.parse("2027-01-01T01:00:00Z"),
        players = ids,
        attackTeam = emptyList(),
        defenseTeam = emptyList(),
        spectatorTeam = spectatorIds,
        mapInfo = map,
        matchBootSpec = boot,
    )
    return MatchView(phase = ServerPhase.IN_GAME, matchId = matchId, game = game)
}

internal class FakeReportClock : ReportClock {
    @Volatile var epochMillis: Long = reportTestEpoch.toEpochMilli()
    @Volatile var nanos: Long = 0L
    @Volatile var extraNanos: Long = 0L

    override fun utcNow(): Instant = Instant.ofEpochMilli(epochMillis).plusNanos(extraNanos)
    override fun monotonicNanos(): Long = nanos

    fun advanceSeconds(seconds: Long) {
        epochMillis += seconds * 1_000L
        nanos += seconds * 1_000_000_000L
    }
}

internal class FakeReportDirectory(players: List<ReportPlayer>) : ReportPlayerDirectory {
    val online = CopyOnWriteArrayList<ReportPlayer>().apply { addAll(players) }

    override fun findByUsername(username: String): ReportPlayer? = online
        .filter { it.username.equals(username, ignoreCase = true) }
        .singleOrNull()

    override fun findByUuid(uuid: UUID): ReportPlayer? = online.singleOrNull { it.uuid == uuid }
}

internal class FakeReportRoles : ReportRoleChecker {
    val calls = AtomicInteger()
    @Volatile var adminUuid: UUID? = null
    @Volatile var fail: Boolean = false
    var beforeResult: (suspend () -> Unit)? = null

    override suspend fun hasGroup(uuid: UUID, group: String): Boolean {
        check(group == "admin")
        calls.incrementAndGet()
        beforeResult?.invoke()
        if (fail) throw IllegalStateException("synthetic role storage failure")
        return uuid == adminUuid
    }
}

internal class FakeReportDelivery : ReportDelivery {
    val calls = AtomicInteger()
    val stored = CopyOnWriteArrayList<ReportSubmission>()
    @Volatile var error: ReportDeliveryError? = null
    @Volatile var delayMillis: Long = 0L
    var beforeResult: (suspend () -> Unit)? = null

    override suspend fun deliver(report: ReportSubmission): ReportDeliveryResult {
        calls.incrementAndGet()
        beforeResult?.invoke()
        if (delayMillis > 0L) delay(delayMillis)
        error?.let { return ReportDeliveryResult.Failed(it) }
        stored.add(report)
        return ReportDeliveryResult.Stored()
    }
}

internal class ReportFixture(
    count: Int = 4,
    private val spectators: Set<UUID> = emptySet(),
    private val includeTeams: Boolean = true,
) {
    val players = (1..count).map { ReportPlayer(UUID(0L, it.toLong()), "Player$it") }
    @Volatile var view = reportTestView(UUID(0L, 100L), players, spectators, includeTeams)
    val directory = FakeReportDirectory(players)
    val clock = FakeReportClock()
    val roles = FakeReportRoles()
    val delivery = FakeReportDelivery()
    private val ids = AtomicInteger(1)
    @Volatile var tick: Long? = null

    val service = ReportService(
        matchView = { view },
        players = directory,
        roles = roles,
        delivery = delivery,
        clock = clock,
        reportIds = ReportIdGenerator { UUID(0L, 1_000L + ids.getAndIncrement()) },
        recordingPosition = object : ReportRecordingPositionProvider {
            override suspend fun capture(
                matchId: UUID,
                reportId: UUID,
                submittedAt: Instant,
            ): ReportRecordingPosition? = tick?.let { ReportRecordingPosition("synthetic-recording", it) }
        },
    )

    fun submit(
        sender: ReportPlayer = players[0],
        targetName: String = players[1].username,
        reason: String = "synthetic reason",
    ): ReportOutcome = runBlocking { service.submit(sender, targetName, reason) }

    fun moveToMatch(matchId: UUID) {
        view = reportTestView(matchId, players, spectators, includeTeams)
    }
}

internal fun expectReportRejected(outcome: ReportOutcome, status: ReportRejectionStatus): ReportOutcome.Rejected {
    check(outcome is ReportOutcome.Rejected && outcome.status == status) { "Expected $status, got $outcome" }
    return outcome
}

internal fun expectReportAccepted(outcome: ReportOutcome): ReportSubmission {
    check(outcome is ReportOutcome.Accepted) { "Expected acceptance, got $outcome" }
    return outcome.report
}

internal fun testReportService() {
    run {
        val f = ReportFixture(3)
        f.tick = 123_456L
        f.clock.extraNanos = 123_456_789L
        val report = expectReportAccepted(f.submit(
            targetName = f.players[1].username.uppercase(Locale.ROOT),
            reason = "  несколько слов причины  ",
        ))
        check(report.reportId == UUID(0L, 1_001L))
        check(report.matchId == UUID(0L, 100L))
        check(report.reporter.uuid == f.players[0].uuid && report.reporter.username == "Player1")
        check(report.target.uuid == f.players[1].uuid && report.target.username == "Player2")
        check(report.reporter.teamId == "blue" && report.reporter.teamName == "Синие")
        check(report.target.teamId == "red" && report.target.teamName == "Красные")
        check(report.mapId == "test_map" && report.modeId == "trigger")
        check(report.reason == "несколько слов причины")
        check(report.submittedAt == reportTestEpoch.plusNanos(123_456_000L))
        check(report.recordingTick == 123_456L && report.recordingId == "synthetic-recording")
        check(f.delivery.stored.single() == report)
    }

    run {
        val f = ReportFixture(3)
        f.view = f.view.copy(phase = ServerPhase.LOBBY)
        expectReportRejected(f.submit(), ReportRejectionStatus.NO_ACTIVE_MATCH)
        check(f.roles.calls.get() == 0 && f.delivery.calls.get() == 0)
        f.view = f.view.copy(phase = ServerPhase.IN_GAME)
        expectReportAccepted(f.submit()) // A lobby rejection consumed no cooldown.
    }

    run {
        val f = ReportFixture(3)
        val outsider = ReportPlayer(UUID(0L, 99L), "Outsider")
        f.directory.online.add(outsider)
        expectReportRejected(f.submit(targetName = outsider.username), ReportRejectionStatus.TARGET_NOT_IN_MATCH)
        expectReportRejected(f.submit(reason = "   "), ReportRejectionStatus.INVALID_REASON)
        expectReportAccepted(f.submit()) // Different-match and syntax rejections are free.
    }

    run {
        val f = ReportFixture(3)
        f.view = reportTestView(UUID(0L, 100L), f.players.drop(1))
        expectReportRejected(f.submit(), ReportRejectionStatus.REPORTER_NOT_IN_MATCH)
        check(f.roles.calls.get() == 0 && f.delivery.calls.get() == 0)
    }

    run {
        val f = ReportFixture(3)
        expectReportRejected(
            f.submit(targetName = f.players[0].username.uppercase(Locale.ROOT)),
            ReportRejectionStatus.SELF_REPORT,
        )
        expectReportAccepted(f.submit()) // UUID self-check rejection consumed no limit.
    }

    run {
        val targetSpectator = ReportFixture(3, spectators = setOf(UUID(0L, 2L)))
        expectReportRejected(targetSpectator.submit(), ReportRejectionStatus.SPECTATOR)
        check(targetSpectator.delivery.calls.get() == 0)
        val reporterSpectator = ReportFixture(3, spectators = setOf(UUID(0L, 1L)))
        expectReportRejected(reporterSpectator.submit(), ReportRejectionStatus.SPECTATOR)
        check(reporterSpectator.delivery.calls.get() == 0)
        val noTeam = ReportFixture(3, includeTeams = false)
        expectReportRejected(noTeam.submit(), ReportRejectionStatus.TEAM_UNCONFIRMED)
        check(noTeam.roles.calls.get() == 0 && noTeam.delivery.calls.get() == 0)
    }

    run {
        val f = ReportFixture(3)
        f.roles.adminUuid = f.players[1].uuid
        expectReportRejected(f.submit(), ReportRejectionStatus.TARGET_ADMIN)
        f.roles.adminUuid = null
        expectReportAccepted(f.submit()) // Admin rejection consumed no limit.
    }

    run {
        val f = ReportFixture(3)
        f.roles.fail = true
        expectReportRejected(f.submit(), ReportRejectionStatus.ROLE_UNCONFIRMED)
        check(f.delivery.calls.get() == 0)
        f.roles.fail = false
        expectReportAccepted(f.submit()) // Unknown role fail-closed rejection consumed no limit.
    }

    run {
        val f = ReportFixture(4)
        expectReportAccepted(f.submit(targetName = f.players[1].username))
        f.clock.advanceSeconds(179L)
        val early = expectReportRejected(
            f.submit(targetName = f.players[2].username),
            ReportRejectionStatus.COOLDOWN,
        )
        check(early.retryAfterSeconds == 1L)
        check(f.delivery.calls.get() == 1 && f.roles.calls.get() == 1)
        f.clock.advanceSeconds(1L)
        expectReportAccepted(f.submit(targetName = f.players[2].username)) // Exactly 180 seconds is allowed.
        f.clock.advanceSeconds(180L)
        expectReportRejected(
            f.submit(targetName = f.players[1].username),
            ReportRejectionStatus.DUPLICATE_TARGET,
        )
        check(f.delivery.calls.get() == 2)
        expectReportAccepted(f.submit(targetName = f.players[3].username)) // Duplicate rejection is free.
        f.clock.advanceSeconds(180L)
        f.moveToMatch(UUID(0L, 101L))
        expectReportAccepted(f.submit(targetName = f.players[1].username)) // New match resets only the per-match pair.
    }

    run {
        val f = ReportFixture(3)
        expectReportAccepted(f.submit())
        f.moveToMatch(UUID(0L, 101L))
        expectReportRejected(
            f.submit(targetName = f.players[2].username),
            ReportRejectionStatus.COOLDOWN,
        ) // Cooldown follows the sender across matches.
        f.clock.advanceSeconds(180L)
        expectReportAccepted(f.submit(targetName = f.players[2].username))
    }

    run {
        val f = ReportFixture(3)
        f.roles.beforeResult = { f.moveToMatch(UUID(0L, 101L)) }
        expectReportRejected(f.submit(), ReportRejectionStatus.MATCH_CHANGED)
        check(f.delivery.calls.get() == 0)
        f.roles.beforeResult = null
        expectReportAccepted(f.submit()) // A changed-match rejection consumed no limit.
    }

    run {
        val f = ReportFixture(3)
        f.delivery.error = ReportDeliveryError.UNAVAILABLE
        val failed = expectReportRejected(f.submit(), ReportRejectionStatus.DELIVERY_NOT_SAVED)
        check(failed.report != null && failed.deliveryError == ReportDeliveryError.UNAVAILABLE)
        check(f.delivery.stored.isEmpty())
        f.delivery.error = null
        expectReportAccepted(f.submit()) // Unsaved delivery consumed neither cooldown nor pair limit.
        expectReportRejected(
            f.submit(targetName = f.players[2].username),
            ReportRejectionStatus.COOLDOWN,
        )
        check(f.delivery.calls.get() == 2)
    }

    run {
        val f = ReportFixture(3)
        val unavailable = ReportService(
            matchView = { f.view },
            players = f.directory,
            roles = f.roles,
            delivery = UnavailableReportDelivery,
            clock = f.clock,
        )
        repeat(2) {
            expectReportRejected(
                runBlocking { unavailable.submit(f.players[0], f.players[1].username, "not stored") },
                ReportRejectionStatus.DELIVERY_NOT_SAVED,
            )
        }
        // The second call reached delivery again: the first one consumed neither limit.
        check(f.roles.calls.get() == 2)
    }

    run {
        val f = ReportFixture(3)
        f.delivery.delayMillis = 25L
        runBlocking {
            val first = async(Dispatchers.Default) {
                f.service.submit(f.players[0], f.players[2].username, "first sender")
            }
            val second = async(Dispatchers.Default) {
                f.service.submit(f.players[1], f.players[2].username, "second sender")
            }
            expectReportAccepted(first.await())
            expectReportAccepted(second.await()) // Limits belong to the sender, not to the target.
        }
        check(f.delivery.calls.get() == 2)
    }

    run {
        val f = ReportFixture(3)
        f.delivery.delayMillis = 50L
        runBlocking {
            val start = CompletableDeferred<Unit>()
            val jobs = (1..16).map {
                async(Dispatchers.Default) {
                    start.await()
                    f.service.submit(f.players[0], f.players[1].username, "simultaneous repeat")
                }
            }
            start.complete(Unit)
            val outcomes = jobs.awaitAll()
            check(outcomes.count { it is ReportOutcome.Accepted } == 1) { outcomes }
            check(outcomes.filterIsInstance<ReportOutcome.Rejected>()
                .all { it.status == ReportRejectionStatus.COOLDOWN }) { outcomes }
        }
        check(f.delivery.calls.get() == 1 && f.delivery.stored.size == 1)
    }

    run {
        val f = ReportFixture(3)
        val events = CopyOnWriteArrayList<String>()
        val service = ReportService(
            matchView = { f.view },
            players = f.directory,
            roles = object : ReportRoleChecker {
                override suspend fun hasGroup(uuid: UUID, group: String): Boolean {
                    events += "role"
                    return false
                }
            },
            delivery = f.delivery,
            clock = f.clock,
            reportIds = ReportIdGenerator { UUID(0L, 1_001L) },
            recordingPosition = object : ReportRecordingPositionProvider {
                override suspend fun capture(matchId: UUID, reportId: UUID, submittedAt: Instant): ReportRecordingPosition {
                    events += "tick"
                    check(matchId == f.view.game!!.gameId && submittedAt == reportTestEpoch)
                    check(reportId == UUID(0L, 1_001L))
                    return ReportRecordingPosition("synthetic-recording", 777L)
                }
            },
        )
        val report = expectReportAccepted(runBlocking {
            service.submit(f.players[0], f.players[1].username, "synthetic reason")
        })
        check(events == listOf("tick", "role")) { events }
        check(report.recordingTick == 777L && report.recordingId == "synthetic-recording")
    }

    run {
        val f = ReportFixture(3)
        var fail = true
        val delivery = object : ReportDelivery {
            override suspend fun deliver(report: ReportSubmission): ReportDeliveryResult {
                return if (fail) ReportDeliveryResult.Failed(ReportDeliveryError.UNAVAILABLE)
                else ReportDeliveryResult.Stored(syntheticReceipt(report))
            }
        }
        val listenerCalls = AtomicInteger()
        val service = ReportService(
            matchView = { f.view },
            players = f.directory,
            roles = f.roles,
            delivery = delivery,
            clock = f.clock,
            acceptanceListeners = listOf(ReportAcceptanceListener { report, receipt ->
                check(receipt.reportId == report.reportId)
                listenerCalls.incrementAndGet()
            }),
        )
        expectReportRejected(
            runBlocking { service.submit(f.players[0], f.players[1].username, "synthetic reason") },
            ReportRejectionStatus.DELIVERY_NOT_SAVED,
        )
        check(listenerCalls.get() == 0)
        fail = false
        expectReportAccepted(runBlocking {
            service.submit(f.players[0], f.players[1].username, "synthetic reason")
        })
        check(listenerCalls.get() == 1)
    }

    println("PASS report contract, participants, spectators, admin, 179/180 seconds, match changes, delivery failures and races")
}
