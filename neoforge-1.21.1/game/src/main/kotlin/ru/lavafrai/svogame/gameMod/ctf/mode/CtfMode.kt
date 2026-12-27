package ru.lavafrai.svogame.gameMod.ctf.mode

import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.gameMod.shared.modes.GameMode
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager

object CtfMode : GameMode {
    override val id = GameModeIds.CTF
    override val displayName = "CTF"

    override fun scoreboardSide(teamName: String): String? = when (teamName) {
        TeamManager.ATTACK_TEAM_NAME, TeamManager.DEFENCE_TEAM_NAME -> teamName
        else -> null
    }
}
