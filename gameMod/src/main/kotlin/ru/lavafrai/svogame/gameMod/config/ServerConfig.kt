package ru.lavafrai.svogame.gameMod.config

import com.mojang.logging.LogUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class ServerConfig(
    val redisUrl: String = "http://localhost:6379",
    val restartParam: String = "java -jar server.jar nogui",
    val testMode: Boolean = true,
    val disableTestModeLoginMessage: Boolean = false,
)

fun loadConfig(): ServerConfig? {
    return try {
        val configFile = File("svo_game_config.json")
        LogUtils.getLogger().info("Loading configuration from ${configFile.absolutePath}")
        if (configFile.exists()) {
            val jsonString = configFile.readText()
            Json.decodeFromString(jsonString)
        } else {
            val json = Json { prettyPrint = true; encodeDefaults = true }
            val exampleConfig = ServerConfig()
            LogUtils.getLogger().warn("Config file does not exist: ${configFile.absolutePath}")
            configFile.writeText(json.encodeToString(exampleConfig))
            exampleConfig
        }
    } catch (e: Exception) {
        e.printStackTrace()
        null
    }
}