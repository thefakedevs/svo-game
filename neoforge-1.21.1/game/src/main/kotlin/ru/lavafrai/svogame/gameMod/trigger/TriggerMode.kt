package ru.lavafrai.svogame.gameMod.trigger

import kotlinx.serialization.json.jsonPrimitive
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.shared.api.MapZone
import ru.lavafrai.svogame.gameMod.shared.api.ModeMapLayer
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.modes.GameMode
import ru.lavafrai.svogame.shared.models.MapId
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.MatchBootSpec
import ru.lavafrai.svogame.shared.models.match.TriggerSides

object TriggerMode : GameMode, ModeMapLayer {
    override val id = GameModeIds.TRIGGER
    override val displayName = "Trigger"
    override val mapLayer get() = this

    override fun validateStart(map: MapId, bootSpec: MatchBootSpec?): Result<Unit> = runCatching {
        requireNotNull(bootSpec) { "Не передан состав trigger" }
        require(bootSpec.modeId == id && map == bootSpec.mapId) { "Карта или режим не совпадают" }
        TriggerSides.validate(bootSpec.roster)
    }

    fun phase(state: GameServerState.InGame) =
        if (state.match.payload["preparationLeft"]?.jsonPrimitive?.content == "0") "Game" else "Preparation"

    fun inBattle(): Boolean {
        val runtime = MatchRuntimeAccess.currentOrNull()?.takeIf { it.isStateInitialized() } ?: return false
        val state = runtime.state as? GameServerState.InGame ?: return false
        return state.game.modeId == id && state.game.result == null && phase(state) == "Game"
    }

    override fun scoreboardSide(teamName: String): String? =
        teamName.takeIf { it.startsWith(TeamManager.TRIGGER_TEAM_PREFIX) }
            ?.removePrefix(TeamManager.TRIGGER_TEAM_PREFIX)?.takeIf { it in TriggerSides.names }

    override fun zone(state: GameServerState.InGame, dimension: String): MapZone? =
        state.mapZone?.takeIf { state.game.mapInfo.bounds.sameDimension(dimension) }
}
