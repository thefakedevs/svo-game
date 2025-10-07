package ru.lavafrai.svogame.gameMod

import com.mojang.logging.LogUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.minecraft.server.MinecraftServer
import net.minecraftforge.common.MinecraftForge
import ru.lavafrai.svogame.gameMod.config.loadConfig
import ru.lavafrai.svogame.gameMod.restarter.NaiveServerRestarter
import ru.lavafrai.svogame.gameMod.restarter.PterodactylServerRestarter
import ru.lavafrai.svogame.gameMod.restarter.ServerRestarter
import kotlin.time.Duration.Companion.seconds


class GameController(
    val mod: SvoGameMod,
    val server: MinecraftServer,
) {
    private val logger = LogUtils.getLogger();
    private val scope = mod.gameModScope
    private val config = loadConfig() ?: run {
        throw IllegalStateException("Failed to load configuration. Please check svo_game_config.json")
    }
    private val serverRestarter: ServerRestarter = PterodactylServerRestarter(config, server)

    init {
        logger.info("[${SvoGameMod.MOD_ID}] GameController initialized")
        MinecraftForge.EVENT_BUS.register(this)

        scope.launch {
            repeat(10) {
                delay(1.seconds)
                if (server.isRunning) {
                    logger.info("Server is running $it")
                }
            }
            serverRestarter.requestRestart()
        }
    }
}