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
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import ru.lavafrai.svogame.shared.models.MapCatalog
import ru.lavafrai.svogame.shared.models.MapArchive
import ru.lavafrai.svogame.shared.models.match.validateTriggerMap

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
        beforeCommit: () -> Unit,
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
        val tmp = File(lockfileFile.path + ".tmp")
        // The launcher acts on this file even after an unrelated manual restart.
        // Do not arm a wipe until the matching state has been persisted.
        try {
            tmp.writeText(lockfileText)
            beforeCommit()
            Files.move(tmp.toPath(), lockfileFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(tmp.toPath())
        }
    }

    fun validateTriggerLoad(spec: MatchBootSpec, catalog: File, limits: ru.lavafrai.svogame.shared.models.ArchiveSettings): MapInfoResult.Success {
        val info = MapCatalog.read(catalog, spec.mapId)
        validateTriggerMap(info, spec.roster)
        MapArchive.check(File(info.archivePath), limits = limits)
        return info
    }

    /** A map ID alone cannot distinguish a fresh world from an old copy of the same map. */
    fun checkPrepared(map: MapId, mode: GameModeId, purpose: EventServerPurpose,
                      matchId: String?, catalog: File): MatchBootSpec? {
        val lock = json.decodeFromString<LockFile>(File(LockFile.FILE_NAME).readText())
        val spec = lock.matchBootSpec
        require(!lock.wipe && lock.mapToLoad == map && lock.modeId == mode && lock.purpose == purpose &&
            spec?.matchId?.toString() == matchId && (spec == null || spec.mapId == map && spec.modeId == mode)) {
            "Карта для этого запуска ещё не загружена. Проверьте подготовку мира перед NeoForge"
        }
        val info = loadMapInfo(catalog)
        require(info is MapInfoResult.Success && info.mapId == map.id) { "Загружена другая карта" }
        if (purpose == EventServerPurpose.MATCH && mode == GameModeIds.TRIGGER)
            validateTriggerMap(info, requireNotNull(spec) { "Нет состава запрошенного матча" }.roster)
        return spec
    }

    fun loadMapInfo(catalog: File = File("maps.json")): MapInfoResult {
        if (emulatedMapInfo != null) return emulatedMapInfo!!

        val infoFile = File("mapinfo.json")
        if (!infoFile.exists()) {
            return MapInfoResult.Error("Map info file not found")
        }
        return try {
            when (val info = json.decodeFromString(MapInfoResult.serializer(), infoFile.readText())) {
                is MapInfoResult.Success -> BoundaryCatalog.apply(info, catalog)
                is MapInfoResult.Error -> info
            }
        } catch (e: Exception) {
            MapInfoResult.Error("Failed to parse map info: ${e.message}")
        }
    }
}
