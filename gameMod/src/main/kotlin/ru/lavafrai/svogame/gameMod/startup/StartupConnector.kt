package ru.lavafrai.svogame.gameMod.startup

import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.shared.models.LockFile
import ru.lavafrai.svogame.shared.models.MapId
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
}