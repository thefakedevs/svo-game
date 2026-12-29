package ru.lavafrai.svogame.gameMod.common.network.test

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.common.network.EventServerCommand
import ru.lavafrai.svogame.gameMod.common.network.NetworkConnector
import ru.lavafrai.svogame.shared.models.SvoTeam
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.EventServerCapabilities
import java.io.File

class TestNetworkConnector(
    val server: MinecraftServer,
    val logger: Logger,
    val json: Json,
    val scope: CoroutineScope
) : NetworkConnector {
    override val events = Channel<EventServerCommand>()
    // A single client can open different worlds without restarting the JVM.
    private val directory = if (server.isDedicatedServer) File(".") else
        server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toFile()
    private val stateFile = File(directory, "svo_game_state.json")
    private val capabilitiesFile = File(directory, "svo_event_server_capabilities.json")

    private fun broadcast(message: String) {
        server.execute {
            server.playerList.broadcastSystemMessage(Component.literal("§e[TestMode] $message"), false)
            logger.info("[TestMode] $message")
        }
    }

    override fun respondWipeCompleted(matchId: String?) {
        respondWipe(success = true, message = null, matchId = matchId)
    }

    override fun publishCapabilities(capabilities: EventServerCapabilities) {
        capabilitiesFile.writeText(json.encodeToString(capabilities))
        broadcast("Capabilities published: modes=${capabilities.installedModes.map { it.id.value }}, maps=${capabilities.availableMaps.map { it.id }}")
    }

    override fun respondWipe(success: Boolean, message: String?, matchId: String?) {
        scope.launch {
            delay(500)
            broadcast("Wipe Response: success=$success, message=$message")
        }
    }

    override fun respondGamePrepared(success: Boolean, message: String?, ongoingGame: OngoingGame?, matchId: String?) {
        scope.launch {
            delay(500)
            broadcast("Game Prepared: success=$success, message=$message")
        }
    }

    override fun respondCancelTrigger(requestId: String, success: Boolean, message: String?) {
        broadcast("Trigger cancel: success=$success, message=$message")
    }

    override fun respondAddPlayer(success: Boolean, message: String?, requestId: String?) {
        scope.launch {
            delay(500)
            broadcast("Player Added: success=$success, message=$message")
        }
    }

    override fun respondEditStopped(success: Boolean, message: String?) {
        scope.launch {
            delay(500)
            broadcast("Edit Stopped: success=$success, message=$message")
        }
    }

    override fun respondGameFinished(wonTeam: SvoTeam?, ongoingGame: OngoingGame) {
        scope.launch {
            delay(1000)
            broadcast("Game Finished: winner=${ongoingGame.result?.winnerId ?: wonTeam}")
        }
    }

    override fun clearState(previous: GameServerState.InGame?) {
        if (stateFile.exists()) stateFile.delete()
        broadcast("State cleared")
    }

    override fun storeState(state: GameServerState) {
        val temp = File(stateFile.path + ".tmp")
        temp.writeText(json.encodeToString(state))
        java.nio.file.Files.move(temp.toPath(), stateFile.toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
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

