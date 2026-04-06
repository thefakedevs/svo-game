package ru.lavafrai.svogame.duelpit

import com.mojang.logging.LogUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class PitParticleSettings(
    /** Включить «свечение» вокруг ямки (счастливый житель). */
    val enabled: Boolean = true,
    /** Минимальная задержка до следующего спавна (тики). */
    val intervalTicksMin: Int = 8,
    /** Максимальная задержка до следующего спавна (тики). */
    val intervalTicksMax: Int = 26,
    /** Вероятность второго партикла в тот же момент (0..1). */
    val secondParticleChance: Double = 0.14,
    /**
     * Вертикальная скорость в пакете (count=0 = режим скорости).
     * Подобрано так, чтобы подъём был примерно до ~1 блока от пола при типичном lifetime.
     */
    val upwardVelocityMin: Double = 0.012,
    val upwardVelocityMax: Double = 0.038,
    /** Горизонтальное «покачивание» (макс. разброс по скорости X/Z). */
    val horizontalSwayStrength: Double = 0.11,
    /** Множитель speed в пакете частиц (случайный в диапазоне). */
    val speedScaleMin: Double = 0.55,
    val speedScaleMax: Double = 1.05,
)

@Serializable
data class DuelPitModConfig(
    val redisUrl: String = "redis://127.0.0.1:6379",
    val particles: PitParticleSettings = PitParticleSettings(),
)

fun loadDuelPitModConfig(): DuelPitModConfig? {
    val logger = LogUtils.getLogger()
    return try {
        val configFile = File("duel_pit_mod.json")
        logger.info("[duel_pit] Loading config from ${configFile.absolutePath}")
        val jsonParser = Json { ignoreUnknownKeys = true }
        if (configFile.exists()) {
            jsonParser.decodeFromString<DuelPitModConfig>(configFile.readText())
        } else {
            val json = Json { prettyPrint = true; encodeDefaults = true }
            val example = DuelPitModConfig()
            configFile.writeText(json.encodeToString(example))
            logger.warn("[duel_pit] Created default duel_pit_mod.json")
            example
        }
    } catch (e: Exception) {
        logger.error("[duel_pit] Failed to load config", e)
        null
    }
}
