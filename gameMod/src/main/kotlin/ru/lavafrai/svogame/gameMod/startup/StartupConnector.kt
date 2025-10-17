package ru.lavafrai.svogame.gameMod.startup

import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.shared.models.LockFile
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.MapInfoResult
import java.io.File

class StartupConnector(
    val json: Json,
) {
    fun requestWipe(map: MapId) {
        val lockfile = LockFile(
            mapToLoad = map,
            wipe = true,
        )
        val lockfileText = json.encodeToString(LockFile.serializer(), lockfile)
        val lockfileFile = File(LockFile.FILE_NAME)
        lockfileFile.writeText(lockfileText)
    }

    fun loadMapInfo(): MapInfoResult {
        val infoFile = File("mapinfo.json")
        if (!infoFile.exists()) {
            return MapInfoResult.Error("Map info file not found")
        }
        val infoText = infoFile.readText()
        return try {
            json.decodeFromString(MapInfoResult.serializer(), infoText)
        } catch (e: Exception) {
            MapInfoResult.Error("Failed to parse map info: ${e.message}")
        }
    }
}