package ru.lavafrai.svogame.gameMod.shared.modes

import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.GameModeDescriptor
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec

interface GameMode {
    val id: GameModeId
    val displayName: String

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
