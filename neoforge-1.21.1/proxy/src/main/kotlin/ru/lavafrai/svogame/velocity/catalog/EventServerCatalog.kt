package ru.lavafrai.svogame.velocity.catalog

import kotlinx.serialization.json.Json
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.match.EventServerCapabilities
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.velocity.connector.channel.MessageChannel

class EventServerCatalog(
    private val channel: MessageChannel,
    private val json: Json,
    private val logger: Logger,
) {
    @Volatile private var cached = EventServerCapabilities(runtimeEnabled = false)

    fun capabilities(): EventServerCapabilities = cached

    fun refresh(): EventServerCapabilities {
        loadFromChannel()?.let { cached = it }
        return cached
    }

    private fun loadFromChannel(): EventServerCapabilities? {
        val raw = try {
            channel.get(RedisPaths.EVENT_SERVER_CAPABILITIES_KEY)
        } catch (e: Exception) {
            logger.warn("Failed to read event-server capabilities: ${e.message}")
            return null
        } ?: return null

        return try {
            json.decodeFromString<EventServerCapabilities>(raw)
        } catch (e: Exception) {
            logger.warn("Failed to parse event-server capabilities: ${e.message}")
            null
        }
    }
}
