package ru.lavafrai.svogame.gameMod.common.config

import com.mojang.logging.LogUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import ru.lavafrai.svogame.shared.models.configs.validated
import ru.lavafrai.svogame.gameMod.shared.modes.schema
import ru.lavafrai.svogame.gameMod.trigger.TriggerRules

@Serializable
data class ServerConfig(
    val enabled: Boolean = false,
    val autoDisableInSingleplayer: Boolean = true,
    /** Enables the self-contained SVOEX workflow in an integrated (singleplayer) server. */
    val singleplayerDevelopment: Boolean = false,
    val redisUrl: String = "redis://localhost:6379",
    val mapsConfigPath: String = "maps.json",
    val availableMaps: List<String> = emptyList(),
    val restartParam: String = "java -jar server.jar nogui",
    val testMode: Boolean = true,
    val archives: ru.lavafrai.svogame.shared.models.ArchiveSettings = ru.lavafrai.svogame.shared.models.ArchiveSettings(),
    val resultDelaySeconds: Int = 10,
    val stateRetryMs: Long = 2000,
    val stateStartupRetryMs: List<Long> = listOf(250,500,1000,2000),
    val resultRetentionSeconds: Long = 21600,
    val redisTimeouts: ru.lavafrai.svogame.shared.models.configs.ProxyTimeouts = ru.lavafrai.svogame.shared.models.configs.ProxyTimeouts(),
    val redisRecovery: ru.lavafrai.svogame.shared.models.configs.RecoveryConfig = ru.lavafrai.svogame.shared.models.configs.RecoveryConfig(),
    val disableTestModeLoginMessage: Boolean = false,
    val ctf: CtfSettings = CtfSettings(),
    val trigger: TriggerRules = TriggerRules(),
    val extraction: ExtractionSettings = ExtractionSettings(),
    val mapMarkers: MapMarkerSettings = MapMarkerSettings(),
    val reportArchive: ru.lavafrai.svogame.shared.models.configs.ReportArchiveSettings =
        ru.lavafrai.svogame.shared.models.configs.ReportArchiveSettings(),
)

@Serializable
data class MapMarkerSettings(
    val fadeStartSeconds: Int = 60,
    val lifetimeSeconds: Int = 90,
) {
    fun validated(): MapMarkerSettings {
        if (fadeStartSeconds in 0 until lifetimeSeconds) return this
        LogUtils.getLogger().warn("Invalid mapMarkers settings {}. Expected 0 <= fadeStartSeconds < lifetimeSeconds. Using defaults.", this)
        return MapMarkerSettings()
    }
}

@Serializable
enum class FlagStandSupply { PUBLIC, ALWAYS, MANUAL }

@Serializable
data class CtfSettings(
    val flagStandSupply: FlagStandSupply = FlagStandSupply.PUBLIC,
    val attackRespawnMaxDistance: Double = 20.0,
    val outOfBoundsSeconds: Long = 10,
    val preparationSeconds: Int = 900,
    val timeoutSeconds: Int = 3600,
    val flagPickupSeconds: Int = 10,
    val flagCaptureRadius: Double = 3.0,
    val timerSeconds: Int = 1800,
    val warningSeconds: Int = 300,
    val timerUpdateMs: Int = 1000,
    val overtimeUpdateMs: Int = 100,
    val titleSeconds: Int = 5,
    val checkIntervalTicks: Int = 40,
    val loginDelayTicks: Int = 60,
    val phaseDelayMs: Int = 300,
)

@Serializable
data class ExtractionSettings(
    val activeSeconds: Long = 2700,
    val escalationSeconds: Long = 600,
    val evacuationSeconds: Long = 300,
    val finaleExtractionMultiplierPercent: Int = 50,
    val startKitId: String = "extraction_start",
    val reviveKitId: String = "extraction_revive",
    val kitsPath: String = "config/svoex/extraction/kits",
    val reviveChannelSeconds: Long = 8,
    val bountyChannelSeconds: Long = 5,
    val channelRadius: Double = 5.0,
    val evacuationRadius: Double = 7.0,
    val evacuationActiveZones: Int = 3,
    val evacuationBossbarUpdateTicks: Int = 10,
)

fun loadConfig(): ServerConfig? {
    return try {
        val configFile = File("svo_game_config.json")
        LogUtils.getLogger().info("Loading configuration from ${configFile.absolutePath}")
        if (configFile.exists()) {
            val jsonString = configFile.readText()
            Json.decodeFromString<ServerConfig>(jsonString).also {
                require(it.resultDelaySeconds >= 0 && it.stateRetryMs > 0) { "resultDelaySeconds / stateRetryMs" }
                require(it.stateStartupRetryMs.all { ms -> ms > 0 } && it.resultRetentionSeconds > 0)
                ru.lavafrai.svogame.shared.models.configs.SvoVelocityConfig(timeouts = it.redisTimeouts,
                    recovery = it.redisRecovery).validated()
                it.trigger.validate()
                it.ctf.schema()
                it.reportArchive.validated()
            }
        } else {
            val json = Json { prettyPrint = true; encodeDefaults = true }
            val exampleConfig = ServerConfig()
            LogUtils.getLogger().warn("Config file does not exist: ${configFile.absolutePath}")
            configFile.writeText(json.encodeToString(exampleConfig))
            exampleConfig
        }
    } catch (e: Exception) {
        LogUtils.getLogger().error("Failed to load svo_game_config.json ({})", e.javaClass.simpleName)
        null
    }
}
