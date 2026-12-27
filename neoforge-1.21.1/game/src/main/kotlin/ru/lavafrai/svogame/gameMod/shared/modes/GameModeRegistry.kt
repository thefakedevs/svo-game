package ru.lavafrai.svogame.gameMod.shared.modes

import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.GameModeDescriptor
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import ru.lavafrai.svogame.gameMod.shared.api.ModeMapLayer

interface GameMode {
    val id: GameModeId
    val displayName: String
    val mapLayer: ModeMapLayer get() = ModeMapLayer.Empty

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

    fun descriptors(): List<GameModeDescriptor> = modes.values.map { mode ->
        GameModeDescriptor(id = mode.id, displayName = mode.displayName)
    }
}
