package ru.lavafrai.svogame.startup

import models.LockFile
import models.MapId
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipInputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

@Serializable
data class MapInfo(
    val id: MapId,
    val archivePath: String,
    val jarPath: String,
    val extractPath: String
)

@Serializable
data class MapsConfig(
    val maps: List<MapInfo>
)

@Serializable
data class StartupConfig(
    val debug: Boolean = false,
    val lockFilePath: String = "svo.json.lock",
    val mapsConfigPath: String = "maps.json",
    val extractBaseDir: String = "extracted"
)

class MapLoader(private val config: StartupConfig) {
    private val json = Json { 
        ignoreUnknownKeys = true
        prettyPrint = true
    }
    
    fun loadMapsConfig(configPath: String): MapsConfig {
        val configFile = File(configPath)
        if (!configFile.exists()) {
            if (config.debug) println("Creating config")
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
                    jarPath = "extracted/desert_map/game.jar",
                    extractPath = "extracted/desert_map"
                ),
                MapInfo(
                    id = MapId("forest_map"),
                    archivePath = "maps/forest_map.zip",
                    jarPath = "extracted/forest_map/game.jar",
                    extractPath = "extracted/forest_map"
                ),
                MapInfo(
                    id = MapId("city_map"),
                    archivePath = "maps/city_map.zip",
                    jarPath = "extracted/city_map/game.jar",
                    extractPath = "extracted/city_map"
                )
            )
        )
        
        File(configPath).writeText(json.encodeToString(defaultConfig))
        println("Config file created: $configPath")
    }
    
    fun loadLockFile(lockFilePath: String): LockFile {
        val lockFile = File(lockFilePath)
        if (!lockFile.exists()) {
            if (config.debug) println("Creating lock file: $lockFilePath")
            generateDefaultLockFile(lockFilePath)
        }
        
        val lockContent = lockFile.readText()
        return json.decodeFromString<LockFile>(lockContent)
    }
    
    private fun generateDefaultLockFile(lockFilePath: String) {
        val defaultLockFile = LockFile(
            mapToLoad = MapId("desert_map")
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
            if (config.debug) println("Created dir: $extractPath")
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
        
        if (config.debug) {
            println("Archive extracted to: $extractPath")
        }
    }
    
    fun runJarFile(jarPath: String, args: Array<String>) {
        val jarFile = File(jarPath)
        if (!jarFile.exists()) {
            throw IllegalArgumentException("JAR file not found: $jarPath")
        }
        
        val command = mutableListOf<String>().apply {
            add("java")
            add("-jar")
            add(jarFile.absolutePath)
            addAll(args)
        }
        
        if (config.debug) {
            println("Starting server")
        }
        
        val processBuilder = ProcessBuilder(command)
        processBuilder.inheritIO()
    }
}

fun loadStartupConfig(): StartupConfig {
    val configFile = File("startup-config.json")
    val json = Json { 
        ignoreUnknownKeys = true
        prettyPrint = true
    }
    
    if (!configFile.exists()) {
        val defaultConfig = StartupConfig()
        configFile.writeText(json.encodeToString(defaultConfig))
        println("Startup config created: startup-config.json")
        return defaultConfig
    }
    
    return json.decodeFromString<StartupConfig>(configFile.readText())
}

fun main(args: Array<String>) {
    try {
        val config = loadStartupConfig()
        val mapLoader = MapLoader(config)
        
        if (config.debug) {
            println("DEBUG MODE")
            println("Lock file: ${config.lockFilePath}")
        }
        
        val mapsConfig = mapLoader.loadMapsConfig(config.mapsConfigPath)
        
        val mapToLoad: MapId

        val lockFile = mapLoader.loadLockFile(config.lockFilePath)
        mapToLoad = lockFile.mapToLoad
        val additionalArgs: Array<String> = args.filter { it != "--lock-file" }.toTypedArray()
        if (config.debug) println("Map: ${mapToLoad.id}")
        
        val mapInfo = mapsConfig.maps.find { it.id == mapToLoad }
            ?: throw IllegalArgumentException("Map '${mapToLoad.id}' not found")
        
        println("Loading map: ${mapInfo.id.id}")

        mapLoader.extractArchive(mapInfo.archivePath, mapInfo.extractPath)

        mapLoader.runJarFile(mapInfo.jarPath, additionalArgs)
        
    } catch (e: Exception) {
        println("Error: ${e.message}")
        if (loadStartupConfig().debug) {
            e.printStackTrace()
        }
    }
}