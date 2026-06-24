package ru.lavafrai.svogame.gameMod.svoex.mode

import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.gameMod.shared.modes.GameMode

object ExtractionMode : GameMode {
    const val LOG_PREFIX = "[SVOEX]"

    override val id = GameModeIds.EXTRACTION
    override val displayName = "Extraction"
}
