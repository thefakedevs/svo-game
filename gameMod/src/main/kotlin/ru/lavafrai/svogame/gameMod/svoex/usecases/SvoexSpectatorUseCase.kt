package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.GameType
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns SVOEX spectator-lock rules and camera target state.
 *
 * The lifecycle host decides when this use case is ticked; the use case itself
 * owns the mode-specific decision tree for dead/offline squad members.
 */
class SvoexSpectatorUseCase(
    private val server: MinecraftServer,
    private val logger: Logger,
) {
    private val targets = ConcurrentHashMap<UUID, UUID>()

    fun tick(players: List<ServerPlayer>, extraction: ExtractionMatchState, tickCounter: Int) {
        players.forEach { player -> enforce(player, extraction, tickCounter) }
    }

    fun enforce(player: ServerPlayer, extraction: ExtractionMatchState, tickCounter: Int = 0) {
        if (!isSquadParticipant(player.uuid, extraction)) {
            if (extraction.roster.spectators.any { it.uuid == player.uuid }) {
                player.setGameMode(GameType.SPECTATOR)
            }
            player.removeTag(EXTRACTION_SQUAD_SPECTATOR_TAG)
            clearTarget(player)
            return
        }

        val status = extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (status == ExtractionPlayerStatus.ALIVE) {
            player.removeTag(EXTRACTION_SQUAD_SPECTATOR_TAG)
            clearTarget(player)
            if (player.gameMode.gameModeForPlayer == GameType.SPECTATOR) {
                player.setCamera(player)
                player.setGameMode(GameType.SURVIVAL)
                logger.info("[SVOEX] Player restored from spectator player=${player.uuid} reason=alive_state")
            }
            return
        }

        if (player.gameMode.gameModeForPlayer != GameType.SPECTATOR) {
            player.setGameMode(GameType.SPECTATOR)
            logger.info("[SVOEX] Player forced into spectator state player=${player.uuid} status=$status")
        }
        player.addTag(EXTRACTION_SQUAD_SPECTATOR_TAG)

        val target = selectTarget(player, extraction)
        if (target != null) {
            player.setCamera(target)
            val oldTarget = targets.put(player.uuid, target.uuid)
            if (oldTarget != target.uuid) {
                logger.info("[SVOEX] Spectator camera locked player=${player.uuid} target=${target.uuid} status=$status")
            }
            if (tickCounter % 10 == 0) {
                player.displayClientMessage(
                    Component.literal("[SVOEX] You are spectating squadmate ${target.scoreboardName}. Wait for revive or squad outcome."),
                    true,
                )
            }
        } else {
            player.setCamera(player)
            if (targets.remove(player.uuid) != null) {
                logger.info("[SVOEX] Spectator camera cleared player=${player.uuid} reason=no_alive_squadmate")
            }
            if (tickCounter % 10 == 0) {
                player.displayClientMessage(
                    Component.literal("[SVOEX] No alive squadmate to spectate. Squad is out unless a revive is possible."),
                    true,
                )
            }
        }
    }

    fun clearTarget(player: ServerPlayer) {
        targets.remove(player.uuid)
    }

    fun clearPlayerState(player: ServerPlayer) {
        player.removeTag(EXTRACTION_SQUAD_SPECTATOR_TAG)
        clearTarget(player)
    }

    fun shouldCancelInteraction(player: ServerPlayer, extraction: ExtractionMatchState): Boolean {
        if (!isSquadParticipant(player.uuid, extraction)) return false
        val status = extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        return status != ExtractionPlayerStatus.ALIVE
    }

    fun shouldCancelTeleport(player: ServerPlayer, extraction: ExtractionMatchState): Boolean {
        if (server.playerList.isOp(player.gameProfile)) return false
        return shouldCancelInteraction(player, extraction)
    }

    fun switchTarget(player: ServerPlayer, direction: Int, extraction: ExtractionMatchState): Boolean {
        if (!isSquadParticipant(player.uuid, extraction)) return false

        val status = extraction.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (status == ExtractionPlayerStatus.ALIVE) return false

        val squadId = squadIdOf(player.uuid, extraction) ?: return false
        val candidates = livingOnlinePlayersInSquad(squadId, extraction)
            .filter { it.uuid != player.uuid }
            .sortedWith(compareBy<ServerPlayer> { it.uuid.toString() })
        if (candidates.isEmpty()) {
            player.setCamera(player)
            clearTarget(player)
            player.sendSystemMessage(Component.literal("[SVOEX] No alive squadmate to spectate."))
            return true
        }

        val currentIndex = candidates.indexOfFirst { it.uuid == targets[player.uuid] }
        val step = if (direction >= 0) 1 else -1
        val nextIndex = if (currentIndex < 0) {
            if (step > 0) 0 else candidates.lastIndex
        } else {
            Math.floorMod(currentIndex + step, candidates.size)
        }
        val target = candidates[nextIndex]
        targets[player.uuid] = target.uuid
        player.setGameMode(GameType.SPECTATOR)
        player.setCamera(target)
        player.displayClientMessage(Component.literal("[SVOEX] Spectating squadmate ${target.scoreboardName}."), true)
        logger.info("[SVOEX] Spectator camera switched player=${player.uuid} target=${target.uuid} direction=$direction")
        return true
    }

    private fun selectTarget(player: ServerPlayer, extraction: ExtractionMatchState): ServerPlayer? {
        val squadId = squadIdOf(player.uuid, extraction) ?: return null
        val candidates = livingOnlinePlayersInSquad(squadId, extraction)
            .filter { it.uuid != player.uuid }
            .sortedWith(compareBy<ServerPlayer> { it.uuid.toString() })
        val currentTarget = targets[player.uuid]
        return candidates.firstOrNull { it.uuid == currentTarget } ?: candidates.firstOrNull()
    }

    private fun isSquadParticipant(playerUuid: UUID, extraction: ExtractionMatchState): Boolean {
        return extraction.roster.sides.any { side -> side.players.any { it.uuid == playerUuid } }
    }

    private fun squadIdOf(playerUuid: UUID, extraction: ExtractionMatchState): String? {
        return extraction.roster.sides
            .firstOrNull { side -> side.players.any { it.uuid == playerUuid } }
            ?.let { side -> side.squadId ?: side.id }
    }

    private fun livingOnlinePlayersInSquad(squadId: String, extraction: ExtractionMatchState): List<ServerPlayer> {
        val side = extraction.roster.sides.firstOrNull { (it.squadId ?: it.id) == squadId } ?: return emptyList()
        return side.players
            .filter { playerId -> (extraction.playerStatuses[playerId.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE) == ExtractionPlayerStatus.ALIVE }
            .mapNotNull { playerId -> server.playerList.getPlayer(playerId.uuid) }
    }

    companion object {
        const val EXTRACTION_SQUAD_SPECTATOR_TAG = "svoex_squad_spectator"
    }
}
