package ru.lavafrai.svogame.gameMod.shared.modes

import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.GameModeDescriptor
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import ru.lavafrai.svogame.gameMod.shared.api.ModeMapLayer

interface GameMode {
    fun descriptor(config: ru.lavafrai.svogame.gameMod.common.config.ServerConfig): GameModeDescriptor =
        GameModeDescriptor(id, displayName)

    val id: GameModeId
    val displayName: String
    val mapLayer: ModeMapLayer get() = ModeMapLayer.Empty

    /** Valid side counts on a maps.json entry, before the mode performs its full world validation. */
    fun sideCounts(row: kotlinx.serialization.json.JsonObject): List<Int> = emptyList()

    /** A mode can group scoreboard entries into sides or reject non-participating teams. */
    fun scoreboardSide(teamName: String): String? = teamName

    fun validateStart(map: MapId, bootSpec: MatchBootSpec?): Result<Unit> = Result.success(Unit)
}

object GameModeRegistry {
    private val modes = linkedMapOf<GameModeId, GameMode>()

    fun register(mode: GameMode) {
        modes[mode.id] = mode
    }

    fun get(modeId: GameModeId): GameMode? = modes[modeId]

    fun installedModes(): List<GameMode> = modes.values.toList()

    fun descriptors(config: ru.lavafrai.svogame.gameMod.common.config.ServerConfig) =
        modes.values.map { it.descriptor(config) }

    fun descriptors(): List<GameModeDescriptor> = modes.values.map { mode ->
        GameModeDescriptor(id = mode.id, displayName = mode.displayName)
    }
}
