package ru.lavafrai.svogame.gameMod.startup

import ru.lavafrai.svogame.shared.models.LockFile
import ru.lavafrai.svogame.shared.models.MapId

class StartupConnector {
    fun requestWipe(map: MapId) {
        val lockfile = LockFile(
            mapToLoad = map,
        )
    }
}