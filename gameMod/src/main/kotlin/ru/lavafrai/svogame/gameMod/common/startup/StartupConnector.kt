package ru.lavafrai.svogame.gameMod.common.startup

import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.shared.models.LockFile
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.EventServerPurpose
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import java.io.File

class StartupConnector(
    val json: Json,
) {
    private var emulatedMapInfo: MapInfoResult? = null

    fun setEmulatedMapInfo(info: MapInfoResult) {
        emulatedMapInfo = info
        println("MapInfo emulation enabled")
    }

    /**
     * Installs a map description for an integrated-server SVOEX session.
     * Persisting it keeps validation and export on the same source of truth as a normal event server.
     */
    fun setLocalMapInfo(info: MapInfoResult.Success) {
        emulatedMapInfo = info
        File("mapinfo.json").writeText(json.encodeToString(MapInfoResult.serializer(), info))
    }

    fun requestWipe(
        map: MapId,
        modeId: GameModeId = GameModeIds.CTF,
        bootSpec: MatchBootSpec? = null,
        purpose: EventServerPurpose = EventServerPurpose.MATCH,
    ) {
        val lockfile = LockFile(
            mapToLoad = map,
            wipe = true,
            modeId = modeId,
            matchBootSpec = bootSpec,
            purpose = purpose,
        )
        val lockfileText = json.encodeToString(LockFile.serializer(), lockfile)
        val lockfileFile = File(LockFile.FILE_NAME)
        lockfileFile.writeText(lockfileText)
    }

    fun loadBootSpec(): MatchBootSpec? {
        val lockfileFile = File(LockFile.FILE_NAME)
        if (!lockfileFile.exists()) return null
        return try {
            val lockfile = json.decodeFromString(LockFile.serializer(), lockfileFile.readText())
            lockfile.matchBootSpec
        } catch (_: Exception) {
            null
        }
    }

    fun loadMapInfo(): MapInfoResult {
        if (emulatedMapInfo != null) return emulatedMapInfo!!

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
