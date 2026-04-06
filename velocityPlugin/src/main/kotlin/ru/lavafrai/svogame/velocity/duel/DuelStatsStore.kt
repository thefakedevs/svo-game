package ru.lavafrai.svogame.velocity.duel

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import ru.lavafrai.svogame.shared.models.duel.DuelLeaderboardEntry
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

@Serializable
data class DuelPlayerStats(
    val gamesPlayed: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val lastKnownName: String? = null,
) {
    fun winRatePercent(): Int =
        if (gamesPlayed <= 0) 0 else ((wins * 100L) / gamesPlayed).toInt()
}

@Serializable
private data class DuelStatsFileV2(
    val players: Map<String, DuelPlayerStats> = emptyMap(),
)

/** Старый формат только побед — миграция при первом запуске. */
@Serializable
private data class DuelStatsFileLegacy(
    val winsByPlayerUuid: Map<String, Int> = emptyMap(),
)

/**
 * Статистика дуэлей по UUID игрока: игры, победы, поражения. Файл [STATS_FILE], миграция с [LEGACY_WINS_FILE].
 */
class DuelStatsStore(
    private val dataDirectory: Path,
    private val json: Json,
    private val logger: Logger,
) {
    private val statsFile: Path = dataDirectory.resolve(STATS_FILE)
    private val legacyWinsFile: Path = dataDirectory.resolve(LEGACY_WINS_FILE)

    private val players = ConcurrentHashMap<String, DuelPlayerStats>()

    fun load() {
        try {
            when {
                statsFile.exists() -> {
                    val parsed = json.decodeFromString<DuelStatsFileV2>(statsFile.readText())
                    synchronized(players) {
                        players.clear()
                        players.putAll(parsed.players)
                    }
                    logger.info("Loaded duel stats ({} players)", players.size)
                }
                legacyWinsFile.exists() -> {
                    val legacy = json.decodeFromString<DuelStatsFileLegacy>(legacyWinsFile.readText())
                    synchronized(players) {
                        players.clear()
                        players.putAll(
                            legacy.winsByPlayerUuid.mapValues { (_, w) ->
                                DuelPlayerStats(gamesPlayed = w, wins = w, losses = 0)
                            },
                        )
                    }
                    logger.info("Migrated duel-wins.json → duel-stats.json ({} players)", players.size)
                    persist()
                }
                else -> {
                    dataDirectory.createDirectories()
                    persist()
                }
            }
        } catch (e: Exception) {
            logger.warn("Failed to load duel stats, starting empty: {}", e.message)
            synchronized(players) { players.clear() }
        }
    }

    fun getStats(player: UUID): DuelPlayerStats =
        players[player.toString()] ?: DuelPlayerStats()

    /**
     * Завершённый матч: победителю +win, проигравшему +loss, обоим +gamesPlayed.
     */
    fun recordMatchFinished(winner: UUID, loser: UUID, winnerName: String? = null, loserName: String? = null) {
        synchronized(players) {
            val w = winner.toString()
            val l = loser.toString()
            val sw = players[w] ?: DuelPlayerStats()
            val sl = players[l] ?: DuelPlayerStats()
            players[w] = sw.copy(
                gamesPlayed = sw.gamesPlayed + 1,
                wins = sw.wins + 1,
                lastKnownName = winnerName?.takeIf { it.isNotBlank() } ?: sw.lastKnownName,
            )
            players[l] = sl.copy(
                gamesPlayed = sl.gamesPlayed + 1,
                losses = sl.losses + 1,
                lastKnownName = loserName?.takeIf { it.isNotBlank() } ?: sl.lastKnownName,
            )
            persist()
        }
    }

    /**
     * Топ по винрейту (при равенстве — больше побед, затем больше матчей).
     */
    fun topLeaderboardEntries(limit: Int, minGames: Int): List<DuelLeaderboardEntry> {
        val minG = minGames.coerceAtLeast(1)
        val lim = limit.coerceAtLeast(1)
        val sorted = synchronized(players) {
            players.entries
                .filter { it.value.gamesPlayed >= minG }
                .sortedWith(
                    compareByDescending<Map.Entry<String, DuelPlayerStats>> { it.value.winRatePercent() }
                        .thenByDescending { it.value.wins }
                        .thenByDescending { it.value.gamesPlayed },
                )
                .take(lim)
        }
        return sorted.mapIndexed { index, (uuidStr, s) ->
            DuelLeaderboardEntry(
                rank = index + 1,
                uuid = uuidStr,
                name = s.lastKnownName?.ifBlank { null } ?: uuidStr.take(8),
                gamesPlayed = s.gamesPlayed,
                wins = s.wins,
                losses = s.losses,
                winRatePercent = s.winRatePercent(),
            )
        }
    }

    private fun persist() {
        try {
            Files.createDirectories(dataDirectory)
            val snapshot = synchronized(players) { players.toMap() }
            statsFile.writeText(json.encodeToString(DuelStatsFileV2(players = snapshot)))
        } catch (e: Exception) {
            logger.error("Failed to persist duel stats", e)
        }
    }

    companion object {
        private const val STATS_FILE = "duel-stats.json"
        private const val LEGACY_WINS_FILE = "duel-wins.json"
    }
}
