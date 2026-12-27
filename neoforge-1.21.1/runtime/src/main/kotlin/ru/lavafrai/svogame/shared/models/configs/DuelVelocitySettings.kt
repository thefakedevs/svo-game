package ru.lavafrai.svogame.shared.models.configs

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.duel.DuelLeaderboardWorldConfig
import ru.lavafrai.svogame.shared.models.duel.DuelPitRegionConfig

@Serializable
data class DuelVelocitySettings(
    val enabled: Boolean = false,
    /** Имя сервера дуэлей в velocity.toml (для маршрутизации и stub-транспорта). */
    val duelServerName: String = "duel",
    val pit: DuelPitRegionConfig = DuelPitRegionConfig(),
    /** Голограмма лидерборда на лобби (координаты и вкл/выкл); данные пишутся в Redis. */
    val leaderboard: DuelLeaderboardWorldConfig = DuelLeaderboardWorldConfig(),
    /** Таймер «готовности» в ямке перед стартом (сек). */
    val pitReadyCountdownSeconds: Int = 10,
    /** Срок действия вызова на дуэль по команде `/duel <ник>` (сек), 15–600. */
    val challengeTtlSeconds: Int = 120,
    /**
     * Максимальное время ожидания (мс) прихода игрока на лобби на прокси перед показом тайтла и личных сообщений победителю/проигравшему.
     * При 0 используется 60 с. Если время вышло без захода на лобби — тайтл и сообщения не отправляются (чтобы не показывать на арене).
     */
    val matchResultTitleDelayMillis: Int = 30_000,
    val spatia: SpatiaControlSettings = SpatiaControlSettings(),
)
