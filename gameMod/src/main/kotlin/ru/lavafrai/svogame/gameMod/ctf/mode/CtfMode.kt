package ru.lavafrai.svogame.gameMod.ctf.mode

import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.gameMod.shared.modes.GameMode

object CtfMode : GameMode {
    override val id = GameModeIds.CTF
    override val displayName = "CTF"
}
