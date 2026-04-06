package ru.lavafrai.svogame.shared.models.configs

import kotlinx.serialization.Serializable

/**
 * HTTP Spatia Control (OpenAPI `spatia-control-http-polling`).
 * Секрет задаётся на стороне Spatia (`spatia.control.httpPolling.secret`).
 */
@Serializable
data class SpatiaControlSettings(
    val enabled: Boolean = false,
    /** Базовый URL API, напр. `http://127.0.0.1:8787/spatia/control/v1` */
    val baseUrl: String = "http://127.0.0.1:8787/spatia/control/v1",
    val secret: String = "",
    /** Preset в Spatia (режим дуэли), см. ваши пресеты. */
    val presetId: String = "duel",
    val mapId: String? = "duel",
    /** Стабильный id потребителя для GET /events. */
    val pollingConsumerId: String = "velocity-duel",
    val pollWaitMillis: Int = 25000,
    val pollLimit: Int = 100,
)
