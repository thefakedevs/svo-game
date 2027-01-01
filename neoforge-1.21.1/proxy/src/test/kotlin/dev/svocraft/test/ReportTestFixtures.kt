package dev.svocraft.test

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ru.lavafrai.svogame.shared.models.configs.ProxyTimeouts
import ru.lavafrai.svogame.shared.models.configs.SvoVelocityConfig
import ru.lavafrai.svogame.velocity.report.ReportCheckResult
import ru.lavafrai.svogame.velocity.report.ReportCheckRole
import ru.lavafrai.svogame.velocity.report.ReportCheckState
import ru.lavafrai.svogame.velocity.report.ReportCheckStatus
import ru.lavafrai.svogame.velocity.report.ReportParticipant
import ru.lavafrai.svogame.velocity.report.ReportStoredReceipt
import ru.lavafrai.svogame.velocity.report.ReportSubmission
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import java.time.Instant
import java.util.UUID

internal val syntheticReportId: UUID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
internal val syntheticMatchId: UUID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
internal val syntheticReporterId: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")
internal val syntheticReportedId: UUID = UUID.fromString("22222222-2222-4222-8222-222222222222")
internal val syntheticReporterCheckId: UUID = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd")
internal val syntheticReportedCheckId: UUID = UUID.fromString("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee")

internal fun syntheticReport(
    reportId: UUID = syntheticReportId,
    matchId: UUID = syntheticMatchId,
    recordTick: Long? = 10_020L,
    submittedAt: Instant = Instant.parse("2027-01-01T12:00:00.123456Z"),
) = ReportSubmission(
    reportId = reportId,
    matchId = matchId,
    reporter = ReportParticipant(syntheticReporterId, "ReporterSyn", "red", "Красные"),
    target = ReportParticipant(syntheticReportedId, "ReportedSyn", "blue", "Синие"),
    mapId = "synthetic-arena",
    modeId = "synthetic-duel",
    reason = "synthetic suspicion",
    submittedAt = submittedAt,
    recordingTick = recordTick,
    recordingId = if (recordTick == null) null else "synthetic-recording",
)

internal fun syntheticReceipt(
    report: ReportSubmission,
    reporterStatus: ReportCheckStatus = ReportCheckStatus.NOT_REQUESTED,
    reportedStatus: ReportCheckStatus = ReportCheckStatus.NOT_REQUESTED,
    reporterCheckId: UUID? = null,
    reportedCheckId: UUID? = null,
) = ReportStoredReceipt(
    reportId = report.reportId,
    matchId = report.matchId,
    submittedAt = report.submittedAt,
    recordTick = report.recordingTick,
    archiveStatus = "PENDING",
    checks = listOf(
        ReportCheckState(
            ReportCheckRole.REPORTER,
            report.reporter.uuid,
            reporterCheckId,
            reporterStatus,
            null,
            report.submittedAt,
        ),
        ReportCheckState(
            ReportCheckRole.REPORTED,
            report.target.uuid,
            reportedCheckId,
            reportedStatus,
            null,
            report.submittedAt,
        ),
    ),
)

private val fixtureJson = Json { explicitNulls = true }

private fun nullableJson(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull
private fun nullableJson(value: Long?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

internal fun savedResponseJson(report: ReportSubmission, receipt: ReportStoredReceipt): String {
    fun checkJson(check: ReportCheckState) = JsonObject(mapOf(
        "role" to JsonPrimitive(check.role.wire),
        "playerUuid" to JsonPrimitive(check.playerUuid.toString()),
        "checkId" to nullableJson(check.checkId?.toString()),
        "deliveryStatus" to JsonPrimitive(check.deliveryStatus.wire),
        "failureReason" to nullableJson(check.failureReason),
        "updatedAt" to JsonPrimitive(check.updatedAt.toString()),
    ))
    return fixtureJson.encodeToString(JsonObject.serializer(), JsonObject(mapOf(
        "id" to JsonPrimitive(report.reportId.toString()),
        "matchId" to JsonPrimitive(report.matchId.toString()),
        "submittedAt" to JsonPrimitive(report.submittedAt.toString()),
        "recordTick" to nullableJson(receipt.recordTick),
        "archiveStatus" to JsonPrimitive(receipt.archiveStatus),
        "checks" to kotlinx.serialization.json.JsonArray(receipt.checks.map(::checkJson)),
    )))
}

internal fun updateResponseJson(
    role: ReportCheckRole,
    playerUuid: UUID,
    result: ReportCheckResult,
): String = fixtureJson.encodeToString(JsonObject.serializer(), JsonObject(mapOf(
    "role" to JsonPrimitive(role.wire),
    "playerUuid" to JsonPrimitive(playerUuid.toString()),
    "checkId" to nullableJson(result.checkId?.toString()),
    "deliveryStatus" to JsonPrimitive(result.status.wire),
    "failureReason" to nullableJson(result.failureReason),
    "updatedAt" to JsonPrimitive("2027-01-01T12:00:00.123456Z"),
)))

internal fun syntheticConfig(url: String, token: String = "synthetic-token") = VelocityConfigHolder(
    SvoVelocityConfig(
        autogenerated = false,
        backendBaseUrl = url,
        backendToken = token,
        timeouts = ProxyTimeouts(
            backendConnectSeconds = 2,
            backendReadSeconds = 2,
            backendWriteSeconds = 2,
        ),
    )
)
