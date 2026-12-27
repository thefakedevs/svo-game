package ru.lavafrai.svogame.velocity.catalog

import kotlinx.serialization.json.Json
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.match.EventServerCapabilities
import ru.lavafrai.svogame.shared.models.match.GameModeDescriptor
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.redis.RedisPaths
import ru.lavafrai.svogame.velocity.connector.channel.MessageChannel
import kotlin.time.Duration.Companion.seconds

class EventServerCatalog(
    private val channel: MessageChannel,
    private val json: Json,
    private val logger: Logger,
) {
    private var cached: EventServerCapabilities? = null
    private var cachedAtMillis: Long = 0

    fun capabilities(): EventServerCapabilities {
        val now = System.currentTimeMillis()
        val current = cached
        if (current != null && now - cachedAtMillis < CACHE_TTL_MS) return current

        val loaded = loadFromChannel()
        if (loaded != null) {
            cached = loaded
            cachedAtMillis = now
            return loaded
        }

        return current ?: FALLBACK
    }

    fun modeIds(): List<String> = capabilities()
        .installedModes
        .map { it.id.value }
        .ifEmpty { listOf(GameModeIds.CTF.value) }
        .sorted()

    fun mapIds(): List<String> = capabilities()
        .availableMaps
        .map { it.id }
        .sorted()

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

    companion object {
        private val CACHE_TTL_MS = 3.seconds.inWholeMilliseconds
        private val FALLBACK = EventServerCapabilities(
            runtimeEnabled = false,
            installedModes = listOf(GameModeDescriptor(GameModeIds.CTF, "CTF")),
            availableMaps = emptyList<MapId>(),
        )
    }
}
