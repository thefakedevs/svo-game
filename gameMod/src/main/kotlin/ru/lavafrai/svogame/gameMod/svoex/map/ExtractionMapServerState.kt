package ru.lavafrai.svogame.gameMod.svoex.map

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.storage.LevelResource
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionZoneRef
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.gameMod.svoex.network.EXTRACTION_MAP_ID
import ru.lavafrai.svogame.gameMod.svoex.network.ExtractionMapNetwork
import ru.lavafrai.svogame.gameMod.svoex.network.ExtractionPointDto
import ru.lavafrai.svogame.gameMod.svoex.network.MapDefinitionS2CPacket
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

object ExtractionMapServerState {
    fun metadata(server: MinecraftServer): ExtractionMapMetadata = ExtractionMapStorage.loadForClient(server) ?: ExtractionMapMetadata.fallback()

    fun sendSnapshotToPlayer(player: ServerPlayer, state: GameServerState?) {
        val metadata = metadata(player.server)
        ExtractionMapNetwork.sendDefinition(player, metadata.toPacket())
        ExtractionMapStorage.imageBytes(player.server, metadata)?.let { bytes ->
            ExtractionMapNetwork.sendImage(player, metadata.mapId, metadata.imageHash, bytes)
        }
        ExtractionMapNetwork.sendMarkers(player, markersPacket(state))
    }

    fun broadcastMarkers(server: MinecraftServer, state: GameServerState?) {
        server.playerList.players.forEach { player -> ExtractionMapNetwork.sendMarkers(player, markersPacket(state)) }
    }

    private fun markersPacket(state: GameServerState?) =
        ru.lavafrai.svogame.gameMod.svoex.network.ExtractionMarkersS2CPacket(
            finalPhase = state is GameServerState.InGame && state.extractionState?.phase == ExtractionPhase.EVACUATION,
            points = extractionPointsFor(state),
        )

    private fun extractionPointsFor(state: GameServerState?): List<ExtractionPointDto> {
        val inGame = state as? GameServerState.InGame ?: return emptyList()
        val extraction = inGame.extractionState ?: return emptyList()
        if (extraction.phase != ExtractionPhase.EVACUATION) return emptyList()
        return extraction.selectedEvacuationZones.mapIndexed { index, zone -> zone.toDto(index) }
    }

    private fun ExtractionZoneRef.toDto(index: Int): ExtractionPointDto {
        val id = UUID.nameUUIDFromBytes("svoex:evacuation:$key".toByteArray(Charsets.UTF_8))
        return ExtractionPointDto(
            type = ExtractionMarkerType.EVACUATION,
            id = id,
            name = "Evacuation ${index + 1}",
            x = x + 0.5,
            y = y.toDouble(),
            z = z + 0.5,
            active = true,
        )
    }
}

data class ExtractionMapMetadata(
    val mapId: String,
    val mode: MapRenderMode,
    val bounds: EventMapBounds,
    val imageHash: String,
    val imagePath: String,
) {
    fun toPacket(): MapDefinitionS2CPacket = MapDefinitionS2CPacket(
        mapId = mapId,
        mode = mode.commandName,
        minX = bounds.minX,
        minZ = bounds.minZ,
        maxX = bounds.maxX,
        maxZ = bounds.maxZ,
        imageWidth = bounds.imageWidth,
        imageHeight = bounds.imageHeight,
        imageHash = imageHash,
    )

    companion object {
        fun fallback(): ExtractionMapMetadata = ExtractionMapMetadata(
            mapId = EXTRACTION_MAP_ID,
            mode = MapRenderMode.TACTICAL,
            bounds = EventMapBounds.fallback(),
            imageHash = "",
            imagePath = "",
        )
    }
}

object ExtractionMapStorage {
    private const val DIRECTORY = "svoex/maps"
    private const val JSON_NAME = "map.json"
    private const val PNG_NAME = "map.png"

    fun directory(server: MinecraftServer): Path = server.getWorldPath(LevelResource.ROOT).resolve(DIRECTORY)
    fun pngPath(server: MinecraftServer): Path = directory(server).resolve(PNG_NAME)
    fun jsonPath(server: MinecraftServer): Path = directory(server).resolve(JSON_NAME)

    fun loadForClient(server: MinecraftServer): ExtractionMapMetadata? = load(server)

    fun load(server: MinecraftServer): ExtractionMapMetadata? = loadFromPath(jsonPath(server))

    fun save(server: MinecraftServer, metadata: ExtractionMapMetadata) {
        Files.createDirectories(directory(server))
        Files.writeString(jsonPath(server), metadata.toJson())
    }

    fun imageBytes(server: MinecraftServer, metadata: ExtractionMapMetadata): ByteArray? {
        if (metadata.imageHash.isBlank()) return null
        val path = directory(server).resolve(metadata.imagePath.ifBlank { PNG_NAME })
        if (!Files.isRegularFile(path)) return null
        return Files.readAllBytes(path)
    }

    private fun loadFromPath(json: Path): ExtractionMapMetadata? {
        if (!Files.isRegularFile(json)) return null
        val text = Files.readString(json)
        val mapId = stringValue(text, "mapId") ?: EXTRACTION_MAP_ID
        val mode = stringValue(text, "mode")?.let(MapRenderMode::fromCommand) ?: MapRenderMode.TACTICAL
        val minX = intValue(text, "minX") ?: return null
        val minZ = intValue(text, "minZ") ?: return null
        val maxX = intValue(text, "maxX") ?: return null
        val maxZ = intValue(text, "maxZ") ?: return null
        val imageWidth = intValue(text, "imageWidth") ?: return null
        val imageHeight = intValue(text, "imageHeight") ?: return null
        val imageHash = stringValue(text, "imageHash") ?: ""
        val imagePath = stringValue(text, "imagePath") ?: PNG_NAME
        return ExtractionMapMetadata(
            mapId = mapId,
            mode = mode,
            bounds = EventMapBounds(minX, minZ, maxX, maxZ, imageWidth, imageHeight),
            imageHash = imageHash,
            imagePath = imagePath,
        )
    }

    private fun ExtractionMapMetadata.toJson(): String {
        val b = bounds
        return """
            {
              "mapId": "$mapId",
              "mode": "${mode.commandName}",
              "minX": ${b.minX},
              "minZ": ${b.minZ},
              "maxX": ${b.maxX},
              "maxZ": ${b.maxZ},
              "imageWidth": ${b.imageWidth},
              "imageHeight": ${b.imageHeight},
              "imageHash": "$imageHash",
              "imagePath": "$imagePath"
            }
        """.trimIndent()
    }

    private fun intValue(text: String, key: String): Int? = Regex("\\\"$key\\\"\\s*:\\s*(-?\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
    private fun stringValue(text: String, key: String): String? = Regex("\\\"$key\\\"\\s*:\\s*\\\"([^\\\"]*)\\\"").find(text)?.groupValues?.get(1)
}
