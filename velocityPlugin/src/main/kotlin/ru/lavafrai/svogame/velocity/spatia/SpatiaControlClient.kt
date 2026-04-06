package ru.lavafrai.svogame.velocity.spatia

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import java.util.concurrent.TimeUnit

class SpatiaControlException(message: String, val httpCode: Int? = null) : RuntimeException(message)

class SpatiaControlClient(
    private val configHolder: VelocityConfigHolder,
    private val json: Json,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val spatia get() = configHolder.config.duel.spatia

    private fun baseUrl(): String = spatia.baseUrl.trimEnd('/')

    fun health(): Boolean {
        val url = "${baseUrl()}/health".toHttpUrl()
        val req = Request.Builder().url(url).get().build()
        http.newCall(req).execute().use { resp ->
            return resp.isSuccessful
        }
    }

    fun createSession(request: CreateSessionRequest): SessionPreparedPayload {
        val body = json.encodeToString(CreateSessionRequest.serializer(), request)
        val url = "${baseUrl()}/sessions".toHttpUrl()
        val req = Request.Builder()
            .url(url)
            .header("X-Spatia-Secret", spatia.secret)
            .post(body.toRequestBody(JSON))
            .build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val err = runCatching { json.decodeFromString<ErrorResponse>(text) }.getOrNull()
                throw SpatiaControlException(
                    err?.message ?: text.ifBlank { "HTTP ${resp.code}" },
                    resp.code,
                )
            }
            return json.decodeFromString<SessionPreparedPayload>(text)
        }
    }

    fun pollEvents(afterEventId: Long): PollEventsResponse {
        val url = "${baseUrl()}/events".toHttpUrl().newBuilder()
            .addQueryParameter("consumerId", spatia.pollingConsumerId)
            .addQueryParameter("afterEventId", afterEventId.toString())
            .addQueryParameter("limit", spatia.pollLimit.coerceIn(1, 100).toString())
            .addQueryParameter("waitMillis", spatia.pollWaitMillis.coerceIn(0, 30000).toString())
            .build()
        val req = Request.Builder()
            .url(url)
            .header("X-Spatia-Secret", spatia.secret)
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val err = runCatching { json.decodeFromString<ErrorResponse>(text) }.getOrNull()
                throw SpatiaControlException(
                    err?.message ?: text.ifBlank { "HTTP ${resp.code}" },
                    resp.code,
                )
            }
            return json.decodeFromString<PollEventsResponse>(text)
        }
    }

    fun parseSessionFinishedPayload(element: kotlinx.serialization.json.JsonElement): SessionFinishedPayload {
        return json.decodeFromJsonElement<SessionFinishedPayload>(element)
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
