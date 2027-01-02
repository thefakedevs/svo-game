package ru.lavafrai.svogame.velocity.report

import kotlinx.coroutines.*
import kotlinx.coroutines.future.await
import kotlinx.serialization.Serializable
import org.slf4j.Logger
import space.arim.libertybans.api.ConsoleOperator
import space.arim.libertybans.api.LibertyBans
import space.arim.libertybans.api.PlayerVictim
import space.arim.libertybans.api.PunishmentType
import space.arim.omnibus.OmnibusProvider
import java.time.Duration
import java.util.UUID

@Serializable
internal data class PunishmentJob(
    val id: String, val reportId: String?, val playerUuid: String,
    val action: String, val duration: String, val reason: String,
)

@Serializable
internal data class PunishmentReceipt(val status: String, val punishmentId: String? = null)

internal fun CoroutineScope.startPunishmentWorker(client: ReportHttpClient, logger: Logger) = launch {
    var failed = false
    while (isActive) {
        try {
            // Resolve before claiming, so jobs stay unclaimed if LibertyBans has not started yet.
            val api = OmnibusProvider.getOmnibus().registry.getProvider(LibertyBans::class.java).orElseThrow()
            val processed = client.processPunishment { job ->
                try {
                    withTimeout(30_000L) { issue(api, job) }
                } catch (error: Exception) {
                    currentCoroutineContext().ensureActive()
                    logger.warn("LibertyBans outcome uncertain for job " + job.id, error)
                    PunishmentReceipt("UNKNOWN")
                }
            }
            failed = false
            if (!processed) delay(2_000L)
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (!failed) logger.warn("Cannot process report punishments", error)
            failed = true
            delay(10_000L)
        }
    }
}

internal suspend fun issue(api: LibertyBans, job: PunishmentJob): PunishmentReceipt {
    val type = when (job.action) {
        "ban" -> PunishmentType.BAN
        "mute" -> PunishmentType.MUTE
        "warn" -> PunishmentType.WARN
        else -> return PunishmentReceipt("REJECTED")
    }
    val duration = when (job.duration) {
        "1h" -> Duration.ofHours(1)
        "1d" -> Duration.ofDays(1)
        "7d" -> Duration.ofDays(7)
        "30d" -> Duration.ofDays(30)
        "permanent" -> Duration.ZERO
        else -> return PunishmentReceipt("REJECTED")
    }
    val reason = job.reportId?.let { "[Репорт " + UUID.fromString(it).toString().take(8) + "] " + job.reason } ?: job.reason
    val issued = api.drafter.draftBuilder()
        .type(type)
        .victim(PlayerVictim.of(UUID.fromString(job.playerUuid)))
        .operator(ConsoleOperator.INSTANCE)
        .duration(duration)
        .reason(reason)
        .build().enactPunishment().await()
    return if (issued.isPresent) PunishmentReceipt("APPLIED", issued.get().identifier.toString())
        else PunishmentReceipt("REJECTED")
}
