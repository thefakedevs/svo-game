package ru.lavafrai.svogame.shared.models.configs

import kotlinx.serialization.Serializable
import java.time.*

@Serializable
data class PublicGames(val minReadyPlayers: Int = 10)

@Serializable
data class BalanceConfig(
    val shuffleBetweenMatches: Boolean = false,
    val reconnectGraceSeconds: Int = 150,
)

@Serializable
data class PublicSchedule(
    val enabled: Boolean = true,
    val timezone: String = "Europe/Moscow",
    val open: String = "16:00",
    val close: String = "23:00",
) {
    fun isOpen(at: Instant): Boolean {
        if (!enabled) return true
        val time = at.atZone(ZoneId.of(timezone)).toLocalTime()
        val start = LocalTime.parse(open)
        val end = LocalTime.parse(close)
        return if (start < end) time >= start && time < end else time >= start || time < end
    }
}

@Serializable
data class VotingConfig(
    val durationSeconds: Int = 30,
    val presets: List<String> = emptyList(),
)

@Serializable
data class ProxyTimeouts(
    val prepareWorldSeconds: Int = 180,
    val prepareMatchSeconds: Int = 10,
    val changePlayerSeconds: Int = 10,
    val connectSeconds: Int = 10,
    val editorSeconds: Int = 300,
    val backendConnectSeconds: Int = 15,
    val backendReadSeconds: Int = 30,
    val backendWriteSeconds: Int = 15,
    val redisConnectMs: Int = 2000,
    val redisReadMs: Int = 2000,
    val redisSubscribeMs: Int = 8000,
    val redisPingIntervalMs: Int = 10000,
    val redisPongMs: Int = 5000,
    val redisPoolWaitMs: Int = 3000,
    val redisPoolCheckSeconds: Int = 10,
    val redisPoolIdleSeconds: Int = 20,
    val lobbyRequestSeconds: Int = 30,
)

@Serializable
data class RecoveryConfig(
    val syncIntervalSeconds: Int = 10,
    val transferAttempts: Int = 3,
    val transferRetrySeconds: Int = 1,
    val returnToLobbyAttempts: Int = 10,
    val returnToLobbyRetrySeconds: Int = 3,
    val pendingReturnSeconds: Int = 300,
    val postConnectSettleMs: Int = 750,
    val retryRedisMs: Int = 1000,
    val retryRedisMaxMs: Int = 15000,
    val spawnTeleportSeconds: Int = 120,
    val startupGraceSeconds: Int = 240,
)

@Serializable
data class ProxyTuning(
    val clockIntervalMs: Int = 500,
    val catalogRefreshSeconds: Int = 3,
    val squadRefreshSeconds: Int = 30,
    val squadDebounceSeconds: Int = 2,
    val transferDelayMs: Int = 800,
    val resultsSeconds: Int = 7,
    val draftSeconds: Int = 10,
    val extractionSquadSize: Int = 4,
    val confirmationSeconds: Int = 30,
    val requestHistorySize: Int = 1024,
)

fun SvoVelocityConfig.validated(): SvoVelocityConfig {
    require(lobbyServerName.isNotBlank() && gameServerName.isNotBlank() && lobbyServerName != gameServerName)
    require(publicGames.minReadyPlayers > 0) { "publicGames.minReadyPlayers должен быть положительным" }
    require(balance.reconnectGraceSeconds >= 0) { "balance.reconnectGraceSeconds не может быть отрицательным" }
    require(voting.durationSeconds > 0) { "voting.durationSeconds должен быть положительным" }
    require(voting.presets.distinct().size == voting.presets.size) { "Повтор в voting.presets" }
    require(voting.presets.all { it.matches(Regex("[a-zA-Z0-9_-]+")) }) { "Некорректный ID в voting.presets" }
    require(runCatching { ZoneId.of(schedule.timezone) }.isSuccess) { "schedule.timezone" }
    val start = runCatching { LocalTime.parse(schedule.open) }.getOrNull() ?: error("schedule.open")
    val end = runCatching { LocalTime.parse(schedule.close) }.getOrNull() ?: error("schedule.close")
    require(start != end) { "schedule.open совпадает с schedule.close" }
    require(recovery.retryRedisMaxMs >= recovery.retryRedisMs) { "recovery.retryRedisMaxMs" }
    val json = kotlinx.serialization.json.Json { encodeDefaults = true }
    fun positive(prefix: String, data: kotlinx.serialization.json.JsonElement, zeroAllowed: Set<String> = emptySet()) {
        for ((key, value) in data as kotlinx.serialization.json.JsonObject) {
            val n = value.toString().toInt()
            require(n > 0 || (n == 0 && key in zeroAllowed)) { "$prefix.$key: недопустимое значение $n" }
        }
    }
    positive("timeouts", json.encodeToJsonElement(ProxyTimeouts.serializer(), timeouts))
    positive("recovery", json.encodeToJsonElement(RecoveryConfig.serializer(), recovery), setOf("postConnectSettleMs"))
    positive("tuning", json.encodeToJsonElement(ProxyTuning.serializer(), tuning),
        setOf("draftSeconds", "transferDelayMs", "resultsSeconds"))
    return this
}
