package ru.lavafrai.svogame.gameMod.mode

import ru.lavafrai.svogame.shared.models.match.GameModeIds

object ExtractionMode : GameMode {
    const val LOG_PREFIX = "[SVOEX]"

    override val id = GameModeIds.EXTRACTION
    override val displayName = "Extraction"
}
