package ru.lavafrai.svogame.gameMod.common.map

import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.storage.LevelResource
import ru.lavafrai.svogame.gameMod.common.map.network.COMMON_MAP_ID
import ru.lavafrai.svogame.gameMod.common.map.network.CommonMapNetwork
import ru.lavafrai.svogame.gameMod.common.map.network.MapDefinitionS2CPacket
import ru.lavafrai.svogame.gameMod.common.map.network.MapMarkersS2CPacket
import java.nio.file.Files
import java.nio.file.Path

object CommonMapServerState {
    private val markerProviders: MutableList<MapMarkerProvider> = mutableListOf(PlayerMapMarkerRegistry)
    private val authorizedMapByPlayer: MutableMap<java.util.UUID, String> = hashMapOf()
    private val lastBaseMarkers: MutableList<ru.lavafrai.svogame.gameMod.common.map.network.MapMarkerDto> = mutableListOf()
    private val lastSentMarkersByPlayer: MutableMap<java.util.UUID, MapMarkersS2CPacket> = hashMapOf()

    fun metadata(server: MinecraftServer): CommonMapMetadata = CommonMapStorage.loadForClient(server) ?: CommonMapMetadata.fallback()

    fun sendSnapshotToPlayer(player: ServerPlayer, markers: MapMarkersS2CPacket = MapMarkersS2CPacket.empty()) {
        val metadata = metadata(player.server)
        rememberBaseMarkers(markers)
        authorizedMapByPlayer[player.uuid] = metadata.mapId
        CommonMapNetwork.sendDefinition(player, metadata.toPacket())
        CommonMapStorage.imageBytes(player.server, metadata)?.let { bytes ->
            CommonMapNetwork.sendImage(player, metadata.mapId, metadata.imageHash, bytes)
        }
        sendMarkers(player, markersFor(player), force = true)
    }

    fun broadcastMarkers(server: MinecraftServer, markers: MapMarkersS2CPacket) {
        rememberBaseMarkers(markers)
        refreshMarkersForAll(server, force = true)
    }

    fun refreshMarkersForAll(server: MinecraftServer, force: Boolean = false) {
        server.playerList.players.forEach { player -> refreshMarkersForPlayer(player, force) }
    }

    fun refreshMarkersForPlayer(player: ServerPlayer, force: Boolean = false) {
        sendMarkers(player, markersFor(player), force)
    }

    fun canUseMap(player: ServerPlayer, mapId: String): Boolean =
        authorizedMapByPlayer[player.uuid] == mapId && metadata(player.server).mapId == mapId

    fun clearPlayer(player: ServerPlayer) {
        authorizedMapByPlayer.remove(player.uuid)
        lastSentMarkersByPlayer.remove(player.uuid)
    }

    fun clearAll() {
        authorizedMapByPlayer.clear()
        lastBaseMarkers.clear()
        lastSentMarkersByPlayer.clear()
    }

    private fun rememberBaseMarkers(markers: MapMarkersS2CPacket) {
        lastBaseMarkers.clear()
        lastBaseMarkers += markers.markers
    }

    private fun markersFor(player: ServerPlayer): MapMarkersS2CPacket {
        val providerMarkers = markerProviders.flatMap { provider -> provider.markersFor(player) }
        return MapMarkersS2CPacket(lastBaseMarkers + providerMarkers)
    }

    private fun sendMarkers(player: ServerPlayer, packet: MapMarkersS2CPacket, force: Boolean) {
        if (!force && lastSentMarkersByPlayer[player.uuid] == packet) return
        lastSentMarkersByPlayer[player.uuid] = packet
        CommonMapNetwork.sendMarkers(player, packet)
    }
}

data class CommonMapMetadata(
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
        fun fallback(): CommonMapMetadata = CommonMapMetadata(
            mapId = COMMON_MAP_ID,
            mode = MapRenderMode.TACTICAL,
            bounds = EventMapBounds.fallback(),
            imageHash = "",
            imagePath = "",
        )
    }
}

object CommonMapStorage {
    private const val DIRECTORY = "svocraft/maps"
    private const val JSON_NAME = "map.json"
    private const val PNG_NAME = "map.png"

    fun directory(server: MinecraftServer): Path = server.getWorldPath(LevelResource.ROOT).resolve(DIRECTORY)
    fun pngPath(server: MinecraftServer): Path = directory(server).resolve(PNG_NAME)
    fun jsonPath(server: MinecraftServer): Path = directory(server).resolve(JSON_NAME)

    fun loadForClient(server: MinecraftServer): CommonMapMetadata? = load(server)

    fun load(server: MinecraftServer): CommonMapMetadata? = loadFromPath(jsonPath(server))

    fun save(server: MinecraftServer, metadata: CommonMapMetadata) {
        Files.createDirectories(directory(server))
        Files.writeString(jsonPath(server), metadata.toJson())
    }

    fun imageBytes(server: MinecraftServer, metadata: CommonMapMetadata): ByteArray? {
        if (metadata.imageHash.isBlank()) return null
        val path = directory(server).resolve(metadata.imagePath.ifBlank { PNG_NAME })
        if (!Files.isRegularFile(path)) return null
        return Files.readAllBytes(path)
    }

    private fun loadFromPath(json: Path): CommonMapMetadata? {
        if (!Files.isRegularFile(json)) return null
        val text = Files.readString(json)
        val mapId = stringValue(text, "mapId") ?: COMMON_MAP_ID
        val mode = stringValue(text, "mode")?.let(MapRenderMode::fromCommand) ?: MapRenderMode.TACTICAL
        val minX = intValue(text, "minX") ?: return null
        val minZ = intValue(text, "minZ") ?: return null
        val maxX = intValue(text, "maxX") ?: return null
        val maxZ = intValue(text, "maxZ") ?: return null
        val imageWidth = intValue(text, "imageWidth") ?: return null
        val imageHeight = intValue(text, "imageHeight") ?: return null
        val imageHash = stringValue(text, "imageHash") ?: ""
        val imagePath = stringValue(text, "imagePath") ?: PNG_NAME
        return CommonMapMetadata(
            mapId = mapId,
            mode = mode,
            bounds = EventMapBounds(minX, minZ, maxX, maxZ, imageWidth, imageHeight),
            imageHash = imageHash,
            imagePath = imagePath,
        )
    }

    private fun CommonMapMetadata.toJson(): String {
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

    private fun intValue(text: String, key: String): Int? = Regex("""\"$key\"\s*:\s*(-?\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull()
    private fun stringValue(text: String, key: String): String? = Regex("""\"$key\"\s*:\s*\"([^\"]*)\"""").find(text)?.groupValues?.get(1)
}
