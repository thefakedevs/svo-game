package ru.lavafrai.svogame.gameMod.svoex.mode

import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.gameMod.shared.modes.GameMode
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.svoex.map.ExtractionMapMarkerExporter

object ExtractionMode : GameMode {
    const val LOG_PREFIX = "[SVOEX]"

    override val id = GameModeIds.EXTRACTION
    override val displayName = "Extraction"
    override val mapLayer = ExtractionMapMarkerExporter
    override fun scoreboardSide(teamName: String) = TeamManager.extractionSquadIdFromTeamName(teamName)
}
