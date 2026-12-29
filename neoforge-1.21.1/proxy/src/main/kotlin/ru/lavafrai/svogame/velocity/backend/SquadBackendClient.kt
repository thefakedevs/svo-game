package ru.lavafrai.svogame.velocity.backend

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import ru.lavafrai.svogame.velocity.util.VelocityConfigHolder
import java.util.UUID
import java.util.concurrent.TimeUnit

class SquadBackendException(message: String, val httpCode: Int? = null) : RuntimeException(message)

class SquadBackendClient(
    private val configHolder: VelocityConfigHolder,
    private val json: Json,
) {
    private val base = OkHttpClient()

    fun getSquadsByUsers(userIds: List<UUID>): List<SquadByUsersResponse> {
        if (userIds.isEmpty()) return emptyList()

        val config = configHolder.config
        val url = "${config.backendBaseUrl.trimEnd('/')}/api/service/squads/by-users".toHttpUrl()
        val body = json.encodeToString(SquadByUsersRequest(userIds = userIds.map(UUID::toString)))
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.backendToken}")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON))
            .build()

        val limits = config.timeouts
        val http = base.newBuilder()
            .connectTimeout(limits.backendConnectSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(limits.backendReadSeconds.toLong(), TimeUnit.SECONDS)
            .writeTimeout(limits.backendWriteSeconds.toLong(), TimeUnit.SECONDS)
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw SquadBackendException(text.ifBlank { "HTTP ${response.code}" }, response.code)
            }
            return json.decodeFromString(text)
        }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
