package ru.lavafrai.svogame.gameMod.shared.modes

import com.mojang.logging.LogUtils
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.common.network.NetworkConnector
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.match.EventServerCapabilities
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import java.io.File
import kotlinx.serialization.json.*
import ru.lavafrai.svogame.shared.models.match.MapCapability

class EventServerCapabilitiesPublisher(
    private val config: ServerConfig,
    private val network: NetworkConnector,
    private val json: Json,
) {
    private val logger = LogUtils.getLogger()

    var preparedMatchId: String? = null

    fun publish(state: GameServerState = GameServerState.Idle) {
        val maps = mapCapabilities()
        val capabilities = EventServerCapabilities(
            runtimeEnabled = true,
            preparedMatchId = preparedMatchId.takeIf { state is GameServerState.Idle },
            installedModes = GameModeRegistry.descriptors(config),
            maps = maps,
            backups = ru.lavafrai.svogame.shared.models.MapEdit.backupNames(),
            availableMaps = maps.map { MapId(it.id) },
            activeMode = (state as? GameServerState.InGame)?.game?.modeId,
        )
        network.publishCapabilities(capabilities)
        if (capabilities.installedModes.any { it.id == GameModeIds.EXTRACTION }) {
            logger.info("[modes] Extraction mode descriptor published")
        }
        logger.info("Published event-server capabilities: {} modes, {} maps", capabilities.installedModes.size, maps.size)
    }

    private var cache: List<MapCapability> = emptyList()
    private var modified: Long? = null

    fun refresh(state: GameServerState) {
        modified = null
        publish(state)
        check(modified != null) { "Не удалось обновить maps.json" }
    }

    private fun mapCapabilities(): List<MapCapability> {
        val file = File(config.mapsConfigPath)
        val time = file.lastModified()
        if (modified == time) return cache
        return runCatching {
            val maps = json.parseToJsonElement(file.readText()).jsonObject.getValue("maps").jsonArray.map { it.jsonObject }
            val byArchive = maps.groupBy({ it.getValue("archivePath").jsonPrimitive.content },
                { it.getValue("id").jsonPrimitive.content })
            val allowed = config.availableMaps.map { it.trim() }.filter { it.isNotBlank() }.toSet()
            val modes = GameModeRegistry.installedModes()
            val result = maps.mapNotNull { row ->
                val id = row.getValue("id").jsonPrimitive.content
                if (allowed.isNotEmpty() && id !in allowed) return@mapNotNull null
                val archive = row.getValue("archivePath").jsonPrimitive.content
                val compatible = modes.associate { it.id.value to it.sideCounts(row) }.filterValues { it.isNotEmpty() }
                MapCapability(id, archive, compatible, byArchive.getValue(archive).sorted())
            }
            require(result.distinctBy { it.id }.size == result.size) { "Дублируются ID карт" }
            cache = result
            modified = time
            result
        }.onFailure { logger.warn("Cannot read map metadata: {}", it.message) }.getOrDefault(cache)
    }
}
