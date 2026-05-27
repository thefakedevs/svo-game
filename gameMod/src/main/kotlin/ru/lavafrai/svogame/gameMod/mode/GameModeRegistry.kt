package ru.lavafrai.svogame.gameMod.mode

import ru.lavafrai.svogame.shared.models.match.GameModeId

interface GameMode {
    val id: GameModeId
    val displayName: String
}

object GameModeRegistry {
    private val modes = linkedMapOf<GameModeId, GameMode>()

    fun register(mode: GameMode) {
        modes[mode.id] = mode
    }

    fun get(modeId: GameModeId): GameMode? = modes[modeId]

    fun installedModes(): List<GameMode> = modes.values.toList()
}
