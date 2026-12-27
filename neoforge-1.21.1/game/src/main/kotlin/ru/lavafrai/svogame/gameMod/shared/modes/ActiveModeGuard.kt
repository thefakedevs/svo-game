package ru.lavafrai.svogame.gameMod.shared.modes

import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.shared.models.match.GameModeId
import ru.lavafrai.svogame.shared.models.match.GameModeIds

object ActiveModeGuard {
    @Volatile
    private var activeModeId: GameModeId? = null

    @JvmStatic
    fun setIdle() {
        activeModeId = null
    }

    @JvmStatic
    fun setActiveMode(modeId: GameModeId?) {
        activeModeId = modeId
    }

    @JvmStatic
    fun setFromState(state: GameServerState) {
        activeModeId = when (state) {
            is GameServerState.InGame -> state.game.modeId
            else -> null
        }
    }

    @JvmStatic
    fun getActiveModeValue(): String? = activeModeId?.value

    fun isActive(modeId: GameModeId): Boolean = activeModeId == modeId

    @JvmStatic
    fun isCtfActive(): Boolean = isActive(GameModeIds.CTF)

    @JvmStatic
    fun usesWorldProtection(): Boolean = isCtfActive() || isActive(GameModeIds.TRIGGER)

    @JvmStatic
    fun isExtractionActive(): Boolean = isActive(GameModeIds.EXTRACTION)
}
