package ru.lavafrai.svogame.gameMod.svoex.usecases

import kotlinx.datetime.Clock
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus

/** Owns SVOEX tick cadence, transient presentation and channel cleanup. */
class SvoexTickUseCase(
    private val server: MinecraftServer,
    private val config: ServerConfig,
    private val channels: SvoexChannelUseCase,
    private val evacuationUi: SvoexEvacuationUiUseCase,
    private val spectator: SvoexSpectatorUseCase,
    private val isInsideActiveExtractionZone: (ServerPlayer, ExtractionMatchState) -> Boolean,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    var tickCounter: Int = 0
        private set

    fun reset() {
        tickCounter = 0
        evacuationUi.clear()
    }

    fun tick(current: GameServerState.InGame, extraction: ExtractionMatchState) {
        tickCounter++
        channels.tick(tickCounter)

        val onlinePlayers = current.game.players
            .mapNotNull { playerId -> server.playerList.getPlayer(playerId.uuid) }
        spectator.tick(onlinePlayers, extraction, tickCounter)

        if (tickCounter % config.extraction.evacuationBossbarUpdateTicks.coerceAtLeast(1) == 0) {
            renderEvacuation(extraction, onlinePlayers)
        }
    }

    fun clearChannels(reason: String, dropTag: Boolean = true) {
        channels.clear(reason, dropTag = dropTag)
    }

    fun clearMatchPresentation(reason: String, dropTag: Boolean = true) {
        clearChannels(reason, dropTag)
        evacuationUi.clear()
        tickCounter = 0
    }

    private fun renderEvacuation(extraction: ExtractionMatchState, onlinePlayers: List<ServerPlayer>) {
        if (extraction.phase != ExtractionPhase.EVACUATION) {
            evacuationUi.clear()
            return
        }

        val alivePlayers = onlinePlayers.filter { player ->
            (extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE) == ExtractionPlayerStatus.ALIVE
        }
        val remainingMillis = (extraction.phaseEndsAtEpochMillis - nowMillis()).coerceAtLeast(0L)
        val totalMillis = config.extraction.evacuationSeconds.coerceAtLeast(1L) * 1000L
        evacuationUi.render(
            extraction = extraction,
            players = alivePlayers,
            remainingMillis = remainingMillis,
            totalMillis = totalMillis,
            tickCounter = tickCounter,
        ) { player -> isInsideActiveExtractionZone(player, extraction) }
    }
}
