package ru.lavafrai.svogame.gameMod.network.test

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.data.GameServerState
import ru.lavafrai.svogame.gameMod.network.NetworkConnector
import ru.lavafrai.svogame.gameMod.network.redis.RedisIncomingEvent
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import java.io.File

class TestNetworkConnector(
    val server: MinecraftServer,
    val logger: Logger,
    val json: Json,
    val scope: CoroutineScope
) : NetworkConnector {
    override val events = Channel<RedisIncomingEvent>()
    private val stateFile = File("svo_game_state.json")

    private fun broadcast(message: String) {
        val component = Component.literal("§e[TestMode] $message")
        server.playerList.broadcastSystemMessage(component, false)
        logger.info("[TestMode] $message")
    }

    override fun respondWipeCompleted() {
        scope.launch {
            delay(1000)
            broadcast("Wipe Completed")
        }
    }

    override fun respondGamePrepared(success: Boolean, message: String?, ongoingGame: OngoingGame?) {
        scope.launch {
            delay(500)
            broadcast("Game Prepared: success=$success, message=$message")
        }
    }

    override fun respondAddPlayer(success: Boolean, message: String?) {
        scope.launch {
            delay(500)
            broadcast("Player Added: success=$success, message=$message")
        }
    }

    override fun respondGameFinished(wonTeam: SvoTeam?, ongoingGame: OngoingGame) {
        scope.launch {
            delay(1000)
            broadcast("Game Finished: winner=$wonTeam")
        }
    }

    override fun clearState() {
        if (stateFile.exists()) stateFile.delete()
        broadcast("State cleared")
    }

    override fun storeState(state: GameServerState) {
        stateFile.writeText(json.encodeToString(state))
    }

    override fun loadStateOrNull(): GameServerState {
        if (!stateFile.exists()) return GameServerState.Idle
        return try {
            json.decodeFromString<GameServerState>(stateFile.readText())
        } catch (e: Exception) {
            logger.error("Failed to load state", e)
            GameServerState.Idle
        }
    }
}

