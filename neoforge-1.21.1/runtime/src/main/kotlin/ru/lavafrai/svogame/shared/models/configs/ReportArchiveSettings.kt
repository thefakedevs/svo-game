package ru.lavafrai.svogame.shared.models.configs

import kotlinx.serialization.Serializable

/** Dedicated game-host archive settings. The token is never shared with Velocity or Redis. */
@Serializable
data class ReportArchiveSettings(
    val enabled: Boolean = false,
    val backendBaseUrl: String = "",
    val backendToken: String = "",
    val workDir: String = "reports/exports",
    val queueCapacity: Int = 4,
    val exportTimeoutSeconds: Long = 300L,
    val uploadTimeoutSeconds: Long = 60L,
    val uploadAttempts: Int = 3,
    val captureRetentionSeconds: Long = 600L,
    val resultRetentionSeconds: Long = 3600L,
    val maxCaptures: Int = 256,
    val recordingsDir: String = "recordings/chunks",
    val recoveryEnabled: Boolean = true,
) {
    fun validated(): ReportArchiveSettings {
        require(workDir.isNotBlank()) { "reportArchive.workDir must not be blank" }
        require(queueCapacity > 0) { "reportArchive.queueCapacity must be positive" }
        require(exportTimeoutSeconds > 0L) { "reportArchive.exportTimeoutSeconds must be positive" }
        require(uploadTimeoutSeconds > 0L) { "reportArchive.uploadTimeoutSeconds must be positive" }
        require(uploadAttempts > 0) { "reportArchive.uploadAttempts must be positive" }
        require(captureRetentionSeconds > 0L) { "reportArchive.captureRetentionSeconds must be positive" }
        require(resultRetentionSeconds >= captureRetentionSeconds) {
            "reportArchive.resultRetentionSeconds must be >= captureRetentionSeconds"
        }
        require(maxCaptures > 0) { "reportArchive.maxCaptures must be positive" }
        require(recordingsDir.isNotBlank()) { "reportArchive.recordingsDir must not be blank" }
        if (enabled) {
            require(backendBaseUrl.isNotBlank()) { "reportArchive.backendBaseUrl is required when enabled" }
            require(backendToken.isNotBlank()) { "reportArchive.backendToken is required when enabled" }
        }
        return this
    }
}
