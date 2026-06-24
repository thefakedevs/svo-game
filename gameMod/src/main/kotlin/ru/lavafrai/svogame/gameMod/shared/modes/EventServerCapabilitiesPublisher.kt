package ru.lavafrai.svogame.gameMod.shared.modes

import com.mojang.logging.LogUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.common.network.NetworkConnector
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.match.EventServerCapabilities
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import java.io.File

class EventServerCapabilitiesPublisher(
    private val config: ServerConfig,
    private val network: NetworkConnector,
    private val json: Json,
) {
    private val logger = LogUtils.getLogger()

    fun publish(state: GameServerState = GameServerState.Idle) {
        val capabilities = EventServerCapabilities(
            runtimeEnabled = true,
            installedModes = GameModeRegistry.descriptors(),
            availableMaps = discoverMaps(),
            activeMode = (state as? GameServerState.InGame)?.game?.modeId,
        )
        network.publishCapabilities(capabilities)
        if (capabilities.installedModes.any { it.id == GameModeIds.EXTRACTION }) {
            logger.info("[modes] Extraction mode descriptor published")
        }
        logger.info("Published event-server capabilities: $capabilities")
    }

    private fun discoverMaps(): List<MapId> {
        val explicit = config.availableMaps.mapNotNull { it.trim().takeIf(String::isNotEmpty) }
        if (explicit.isNotEmpty()) return explicit.distinct().map(::MapId)

        val mapsFile = File(config.mapsConfigPath)
        if (!mapsFile.exists()) return emptyList()

        return try {
            json.decodeFromString(MapsConfig.serializer(), mapsFile.readText())
                .maps
                .mapNotNull { it.id?.takeIf { id -> id.id.isNotBlank() } }
                .distinctBy { it.id }
        } catch (e: Exception) {
            logger.warn("Failed to read maps catalog from ${mapsFile.absolutePath}: ${e.message}")
            emptyList()
        }
    }

    @Serializable
    private data class MapsConfig(val maps: List<MapEntry> = emptyList())

    @Serializable
    private data class MapEntry(val id: MapId? = null)
}
