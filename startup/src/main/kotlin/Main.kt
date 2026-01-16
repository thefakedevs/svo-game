package ru.lavafrai.svogame.startup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.shared.models.AABB
import ru.lavafrai.svogame.shared.models.Coordinates
import ru.lavafrai.svogame.shared.models.LockFile
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.MapInfoResult
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

@Serializable
data class MapInfo(
    val id: MapId? = null,
    val archivePath: String,
    val extractPath: String,
    val respawns: RespawnList,
    val safezones: List<AABB>,
    val attackRespawnZone: AABB
)

@Serializable
data class MapsConfig(
    val maps: List<MapInfo>,
    val serverArgs: List<String> = listOf()
)

@Serializable
data class RespawnList(
    val attackRespawn: Coordinates,
    val defenseRespawn: Coordinates,
)

class MapLoader {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    fun loadMapsConfig(configPath: String): MapsConfig {
        val configFile = File(configPath)
        if (!configFile.exists()) {
            println("Creating config")
            generateDefaultMapsConfig(configPath)
        }

        val configContent = configFile.readText()
        return json.decodeFromString<MapsConfig>(configContent)
    }

    private fun generateDefaultMapsConfig(configPath: String) {
        val defaultConfig = MapsConfig(
            maps = listOf(
                MapInfo(
                    id = MapId("desert_map"),
                    archivePath = "maps/desert_map.zip",
                    extractPath = "extracted/desert_map",
                    respawns = RespawnList(
                        defenseRespawn = Coordinates("overworld", 0,0,0),
                        attackRespawn = Coordinates("overworld", 1,1,1)
                    ),
                    safezones = listOf(AABB("overworld", 0,0,0, 10,10,10), AABB("overworld", 20,20,20, 30,30,30)),
                    attackRespawnZone = AABB("overworld", 5,5,5, 15,15,15)
                ),
                MapInfo(
                    id = MapId("forest_map"),
                    archivePath = "maps/forest_map.zip",
                    extractPath = "extracted/forest_map",
                    respawns = RespawnList(
                        defenseRespawn = Coordinates("overworld", 0,0,0),
                        attackRespawn = Coordinates("overworld", 1,1,1)
                    ),
                    safezones = listOf(AABB("overworld", 0,0,0, 10,10,10), AABB("overworld", 20,20,20, 30,30,30)),
                    attackRespawnZone = AABB("overworld", 5,5,5, 15,15,15)
                ),
                MapInfo(
                    id = MapId("city_map"),
                    archivePath = "maps/city_map.zip",
                    extractPath = "extracted/city_map",
                    respawns = RespawnList(
                        defenseRespawn = Coordinates("overworld", 0,0,0),
                        attackRespawn = Coordinates("overworld", 1,1,1)
                    ),
                    safezones = listOf(AABB("overworld", 0,0,0, 10,10,10), AABB("overworld", 20,20,20, 30,30,30)),
                    attackRespawnZone = AABB("overworld", 5,5,5, 15,15,15)
                )
            ),
            serverArgs = listOf(
                "-Xms20G",
                "-Xmx20G",
                "-XX:+AlwaysPreTouch",
                "-XX:+DisableExplicitGC",
                "-XX:+ParallelRefProcEnabled",
                "-XX:+PerfDisableSharedMem",
                "-XX:+UnlockExperimentalVMOptions",
                "-XX:+UseG1GC",
                "-XX:G1HeapRegionSize=8M",
                "-XX:G1HeapWastePercent=5",
                "-XX:G1MaxNewSizePercent=40",
                "-XX:G1MixedGCCountTarget=4",
                "-XX:G1MixedGCLiveThresholdPercent=90",
                "-XX:G1NewSizePercent=30",
                "-XX:G1RSetUpdatingPauseTimePercent=5",
                "-XX:G1ReservePercent=20",
                "-XX:InitiatingHeapOccupancyPercent=15",
                "-XX:MaxGCPauseMillis=200",
                "-XX:MaxTenuringThreshold=1",
                "-XX:SurvivorRatio=32",
                "-Dusing.aikars.flags=https://mcflags.emc.gs",
                "-Daikars.new.flags=true",
                "-Dlog4j2.formatMsgNoLookups=true",
                "-Dterminal.jline=false",
                "-Dterminal.ansi=true",
                "-DPaper.IgnoreJavaVersion=true"
            )
        )

        File(configPath).writeText(json.encodeToString(defaultConfig))
        println("Config file created: $configPath")
    }

    fun loadLockFile(lockFilePath: String): LockFile {
        val lockFile = File(lockFilePath)
        if (!lockFile.exists()) {
            println("Creating lock file: $lockFilePath")
            generateDefaultLockFile(lockFilePath)
        }

        val lockContent = lockFile.readText()
        return json.decodeFromString<LockFile>(lockContent)
    }

    private fun generateDefaultLockFile(lockFilePath: String) {
        val defaultLockFile = LockFile(
            mapToLoad = MapId("svo"),
            wipe = false,
        )

        File(lockFilePath).writeText(json.encodeToString(defaultLockFile))
        println("Lock file created: $lockFilePath")
    }

    fun extractArchive(archivePath: String, extractPath: String) {
        val archiveFile = File(archivePath)
        if (!archiveFile.exists()) {
            throw IllegalArgumentException("Archive not found: $archivePath")
        }

        val extractDir = File(extractPath)
        if (!extractDir.exists()) {
            extractDir.mkdirs()
            println("Created dir: $extractPath")
        }

        ZipInputStream(FileInputStream(archiveFile)).use { zipIn ->
            var entry = zipIn.nextEntry

            while (entry != null) {
                val filePath = File(extractDir, entry.name)

                if (!entry.isDirectory) {
                    filePath.parentFile?.mkdirs()

                    FileOutputStream(filePath).use { output ->
                        zipIn.copyTo(output)
                    }
                } else {
                    filePath.mkdirs()
                }

                zipIn.closeEntry()
                entry = zipIn.nextEntry
            }
        }

        println("Archive extracted to: $extractPath")
    }

    fun runServer(serverArgs: List<String>) {
        val javaCommand = mutableListOf<String>().apply {
            add("java")
            addAll(serverArgs)

            val unixArgsFile = File("/home/container/libraries/net/minecraftforge/forge/1.20.1-47.4.8/unix_args.txt")
            if (unixArgsFile.exists()) {
                add("@${unixArgsFile.absolutePath}")
            } else {
                add("-jar")
                add("server.jar")
                add("nogui")
            }
        }

        println("Starting server with command: ${javaCommand.joinToString(" ")}")

        val processBuilder = ProcessBuilder(javaCommand)
        processBuilder.inheritIO()
        processBuilder.directory(File("."))

        try {
            val process = processBuilder.start()
            val exitCode = process.waitFor()
            println("Server process exited with code: $exitCode")
            System.exit(exitCode)
        } catch (e: Exception) {
            println("Failed to start server: ${e.message}")
            e.printStackTrace()
            System.exit(1)
        }
    }

    fun updateLockFile(lockFilePath: String, lockFile: LockFile) {
        File(lockFilePath).writeText(json.encodeToString(lockFile))
        println("Lock file updated: $lockFilePath")
    }

    fun saveMapInfoResult(mapInfoPath: String, result: MapInfoResult) {
        File(mapInfoPath).writeText(json.encodeToString(result))
        println("MapInfo saved: $mapInfoPath")
    }

    fun deleteLockFile(lockFilePath: String) {
        val lockFile = File(lockFilePath)
        if (lockFile.exists()) {
            lockFile.delete()
            println("Lock file deleted: $lockFilePath")
        }
    }
}


fun main() {
    val mapLoader = MapLoader()
    val lockFilePath = "svo.json.lock"
    val mapInfoPath = "mapinfo.json"

    try {
        val mapsConfig = mapLoader.loadMapsConfig("maps.json")

        val mapToLoad: MapId?

        var lockFile = mapLoader.loadLockFile(lockFilePath)
        mapToLoad = lockFile.mapToLoad
        println("Map: ${mapToLoad?.id}")

        val mapInfo = mapsConfig.maps.find { it.id == mapToLoad }
            ?: throw IllegalArgumentException("Map '${mapToLoad?.id}' not found")

        println("Loading map: ${mapInfo.id?.id}")

        if (lockFile.wipe) {
            println("Wipe map")
            File("world").deleteRecursively()
            mapLoader.extractArchive(mapInfo.archivePath, mapInfo.extractPath)

            lockFile = lockFile.copy(wipe = false)
            mapLoader.updateLockFile(lockFilePath, lockFile)
        }

        // Сохраняем успешную загрузку mapinfo
        val mapInfoResult = MapInfoResult.Success(
            mapId = mapInfo.id?.id ?: "unknown",
            archivePath = mapInfo.archivePath,
            extractPath = mapInfo.extractPath,
            attackRespawn = mapInfo.respawns.attackRespawn,
            defenseRespawn = mapInfo.respawns.defenseRespawn,
            safezones = mapInfo.safezones,
            attackRespawnZone = mapInfo.attackRespawnZone
        )
        mapLoader.saveMapInfoResult(mapInfoPath, mapInfoResult)
        mapLoader.deleteLockFile(lockFilePath)
        mapLoader.runServer(mapsConfig.serverArgs)


    } catch (e: Exception) {
        println("Error: ${e.message}")
        e.printStackTrace()

        // Сохраняем ошибку в mapinfo.json
        val errorResult = MapInfoResult.Error(
            errorMessage = e.message ?: "Unknown error"
        )
        mapLoader.saveMapInfoResult(mapInfoPath, errorResult)

        System.exit(1)
    }
}