package ru.lavafrai.svogame.shared.models.duel

import kotlinx.serialization.Serializable

/**
 * Настройки голограммы лидерборда на лобби: пишет Velocity в Redis, читает duel_pit.
 */
@Serializable
data class DuelLeaderboardWorldConfig(
    val enabled: Boolean = false,
    val dimension: String = "minecraft:overworld",
    /** Координаты верхней строки (заголовок); следующие строки ниже по Y с шагом [lineSpacing]. */
    val anchorX: Double = 0.5,
    val anchorY: Double = 80.0,
    val anchorZ: Double = 0.5,
    /** Сколько мест в топе (без строки заголовка). */
    val topCount: Int = 10,
    /** Минимум сыгранных матчей, чтобы попасть в топ. */
    val minGamesPlayed: Int = 1,
    /** Расстояние между строками по Y (блоки). */
    val lineSpacing: Double = 0.3,
    val title: String = "Duels — top by win rate",
)
