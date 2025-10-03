package ru.lavafrai.svogame.gameMod

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import net.minecraftforge.fml.common.Mod

@Mod(SvoGameMod.MOD_ID)
class SvoGameMod {
    val gameModScope = CoroutineScope(Dispatchers.Default)
    val gameController = GameController(this)

    init {

    }

    companion object {
        const val MOD_ID: String = "svocraft"

    }
}
