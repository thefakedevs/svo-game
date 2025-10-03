package ru.lavafrai.svogame.startup

import models.LockFile
import models.MapId
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipInputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class MapInfo(
    val id: MapId? = null,
    val archivePath: String,
    val extractPath: String
)

@Serializable
data class MapsConfig(
    val maps: List<MapInfo>,
    val serverArgs: List<String> = listOf()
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
                    extractPath = "extracted/desert_map"
                ),
                MapInfo(
                    id = MapId("forest_map"),
                    archivePath = "maps/forest_map.zip",
                    extractPath = "extracted/forest_map"
                ),
                MapInfo(
                    id = MapId("city_map"),
                    archivePath = "maps/city_map.zip",
                    extractPath = "extracted/city_map"
                )
            ),
            serverArgs = listOf(
                "-Xms24G",
                "-Xmx24G",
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
            mapToLoad = MapId("desert_map"),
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

    fun runServer(serverArgs: List<String>, additionalArgs: Array<String>) {
        val javaCommand = mutableListOf<String>().apply {
            add("java")
            addAll(serverArgs)

            val unixArgsFile = File("unix_args.txt")
            if (unixArgsFile.exists()) {
                add("@${unixArgsFile.absolutePath}")
            } else {
                add("-jar")
                add("server.jar")
                add("nogui")
            }

            addAll(additionalArgs)
        }

        println("Starting server with command: ${javaCommand.joinToString(" ")}")

        val processBuilder = ProcessBuilder(javaCommand)
        processBuilder.inheritIO()
        processBuilder.directory(File("."))

        try {
            val process = processBuilder.start()
            val exitCode = process.waitFor()
            println("Server process exited with code: $exitCode")
        } catch (e: Exception) {
            throw IllegalArgumentException("Failed to start server: ${e.message}", e)
        }
    }

    fun updateLockFile(lockFilePath: String, lockFile: LockFile) {
        File(lockFilePath).writeText(json.encodeToString(lockFile))
        println("Lock file updated: $lockFilePath")
    }
}


fun main(args: Array<String>) {
    try {
        val mapLoader = MapLoader()
        
        val mapsConfig = mapLoader.loadMapsConfig("maps.json")
        
        val mapToLoad: MapId?

        var lockFile = mapLoader.loadLockFile("svo.json.lock")
        mapToLoad = lockFile.mapToLoad
        val additionalArgs = args
        println("Map: ${mapToLoad?.id}")
        
        val mapInfo = mapsConfig.maps.find { it.id == mapToLoad }
            ?: throw IllegalArgumentException("Map '${mapToLoad?.id}' not found")
        
        println("Loading map: ${mapInfo.id?.id}")

        if (lockFile.wipe) {
            println("Wipe map")
            File("world").deleteRecursively()
            mapLoader.extractArchive(mapInfo.archivePath, mapInfo.extractPath)
            
            lockFile = lockFile.copy(wipe = false)
            mapLoader.updateLockFile("svo.json.lock", lockFile)
        }

        mapLoader.runServer(mapsConfig.serverArgs, additionalArgs)
        
    } catch (e: Exception) {
        println("Error: ${e.message}")
        e.printStackTrace()
    }
}