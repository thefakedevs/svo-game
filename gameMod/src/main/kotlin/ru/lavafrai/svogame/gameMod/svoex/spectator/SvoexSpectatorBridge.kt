package ru.lavafrai.svogame.gameMod.svoex.spectator

import com.mojang.logging.LogUtils
import kotlinx.datetime.Clock
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.GameType
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess
import ru.lavafrai.svogame.gameMod.svoex.dogtag.SvoexDogTagReviveRegistry
import ru.lavafrai.svogame.gameMod.svoex.network.SvoexSpectatorNetwork
import ru.lavafrai.svogame.gameMod.svoex.network.SvoexSpectatorStatePacket
import ru.lavafrai.svogame.gameMod.svoex.state.SvoexPlayerLifeState
import ru.lavafrai.svogame.gameMod.svoex.state.SvoexPlayerStateStorage
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.match.GameModeIds
import ru.lavafrai.svogame.shared.models.match.MatchSide
import java.util.UUID

object SvoexSpectatorBridge {
    private val logger = LogUtils.getLogger()
    private val cameraIndexes = mutableMapOf<UUID, Int>()

    @JvmStatic
    fun shouldBlockServerAction(player: ServerPlayer?): Boolean {
        if (player == null) return false
        if (player.hasPermissions(2)) return false
        if (player.gameMode.gameModeForPlayer != GameType.SPECTATOR) return false
        return isSpecialSpectator(player)
    }

    @JvmStatic
    fun isSpecialSpectator(player: ServerPlayer?): Boolean {
        if (player == null || !isExtractionActive()) return false
        return SvoexPlayerStateStorage.data(player.server).lifeState(player.uuid) != SvoexPlayerLifeState.ALIVE
    }

    fun markAlive(player: ServerPlayer) {
        val before = SvoexPlayerStateStorage.data(player.server).lifeState(player.uuid)
        SvoexPlayerStateStorage.data(player.server).markAlive(player.uuid)
        cameraIndexes.remove(player.uuid)
        SvoexSpectatorNetwork.sendToPlayer(player, inactivePacket())
        logger.info("[SVOEX][PLAYER_STATE] markAlive player=${player.scoreboardName} uuid=${player.uuid} before=$before after=ALIVE")
    }

    fun markDown(player: ServerPlayer, teamId: String?) {
        val storage = SvoexPlayerStateStorage.data(player.server)
        val before = storage.lifeState(player.uuid)
        storage.setState(
            playerUuid = player.uuid,
            state = SvoexPlayerLifeState.DOWN,
            teamId = teamId,
            showName = player.name.string,
        )
        logger.info("[SVOEX][PLAYER_STATE] markDown online player=${player.scoreboardName} uuid=${player.uuid} team=$teamId before=$before after=DOWN")
        forceSpectator(player, forceOperators = true)
    }

    fun markDown(serverPlayer: ServerPlayer, ownerUuid: UUID, teamId: String?, showName: String?) {
        val storage = SvoexPlayerStateStorage.data(serverPlayer.server)
        val before = storage.lifeState(ownerUuid)
        storage.setState(
            playerUuid = ownerUuid,
            state = SvoexPlayerLifeState.DOWN,
            teamId = teamId,
            showName = showName,
        )
        logger.info("[SVOEX][PLAYER_STATE] markDown owner=$ownerUuid team=$teamId showName=$showName before=$before after=DOWN anchor=${serverPlayer.scoreboardName}")
        serverPlayer.server.playerList.getPlayer(ownerUuid)?.let { forceSpectator(it, forceOperators = true) }
    }

    fun markEliminated(player: ServerPlayer, teamId: String?) {
        val storage = SvoexPlayerStateStorage.data(player.server)
        val before = storage.lifeState(player.uuid)
        storage.setState(
            playerUuid = player.uuid,
            state = SvoexPlayerLifeState.ELIMINATED,
            teamId = teamId,
            showName = player.name.string,
        )
        logger.info("[SVOEX][PLAYER_STATE] markEliminated online player=${player.scoreboardName} uuid=${player.uuid} team=$teamId before=$before after=ELIMINATED")
        forceSpectator(player, forceOperators = true)
    }

    fun markEliminated(server: net.minecraft.server.MinecraftServer, ownerUuid: UUID, teamId: String?, showName: String?) {
        val online = server.playerList.getPlayer(ownerUuid)
        val storage = SvoexPlayerStateStorage.data(server)
        val before = storage.lifeState(ownerUuid)
        storage.setState(
            playerUuid = ownerUuid,
            state = SvoexPlayerLifeState.ELIMINATED,
            teamId = teamId,
            showName = online?.name?.string ?: showName,
        )
        logger.info("[SVOEX][PLAYER_STATE] markEliminated owner=$ownerUuid online=${online != null} team=$teamId showName=${online?.name?.string ?: showName} before=$before after=ELIMINATED")
        online?.let { forceSpectator(it, forceOperators = true) }
    }

    fun eliminateSquadIfWiped(anchor: ServerPlayer, teamId: String?) {
        if (teamId == null || !isSquadWiped(anchor, teamId)) return
        val current = currentExtractionGame() ?: return
        val side = current.matchBootSpec?.roster?.sides?.firstOrNull { sameSquadId(it.id, teamId) } ?: return
        val storage = SvoexPlayerStateStorage.data(anchor.server)
        logger.info("[SVOEX][PLAYER_STATE] squadWipe team=$teamId anchor=${anchor.scoreboardName} members=${side.players.map { it.uuid }}")
        side.players.forEach { playerId ->
            val online = anchor.server.playerList.getPlayer(playerId.uuid)
            val existing = storage.get(playerId.uuid)
            storage.setState(
                playerUuid = playerId.uuid,
                state = SvoexPlayerLifeState.ELIMINATED,
                teamId = teamId,
                showName = online?.name?.string ?: existing?.showName,
            )
            logger.info("[SVOEX][PLAYER_STATE] squadWipeMember uuid=${playerId.uuid} online=${online != null} team=$teamId previous=${existing?.state} after=ELIMINATED")
            online?.let { forceSpectator(it, forceOperators = true) }
        }
    }

    fun forceSpectator(player: ServerPlayer, forceOperators: Boolean = false) {
        if (!isSpecialSpectator(player)) return
        if (!forceOperators && player.hasPermissions(2)) {
            sync(player)
            return
        }
        enforceSpectatorCamera(player)
    }

    fun guardNonOperatorSpectator(player: ServerPlayer) {
        if (player.hasPermissions(2) || !isSpecialSpectator(player)) return
        enforceSpectatorCamera(player)
    }

    fun reselectAfterTargetDeath(player: ServerPlayer, deadTargetUuid: UUID) {
        reselectSpectator(player, "target_death:$deadTargetUuid", forceOperators = false)
    }

    fun reselectSpectator(player: ServerPlayer, reason: String, forceOperators: Boolean = false) {
        if (!isSpecialSpectator(player)) return
        if (!forceOperators && player.hasPermissions(2)) {
            sync(player)
            return
        }
        logger.info("[SVOEX][SPECTATOR] reselect player=${player.scoreboardName} uuid=${player.uuid} reason=$reason currentCamera=${player.getCamera().uuid}")
        cameraIndexes.remove(player.uuid)
        enforceSpectatorCamera(player)
    }

    private fun enforceSpectatorCamera(player: ServerPlayer) {
        if (player.gameMode.gameModeForPlayer != GameType.SPECTATOR) {
            logger.info("[SVOEX][SPECTATOR] forcing gamemode player=${player.scoreboardName} uuid=${player.uuid} from=${player.gameMode.gameModeForPlayer} to=SPECTATOR")
            player.setGameMode(GameType.SPECTATOR)
        }
        val targets = visibleTargets(player)
        val currentCamera = player.getCamera()
        if (currentCamera != player && targets.none { it.uuid == currentCamera.uuid }) {
            logger.info("[SVOEX][SPECTATOR] current camera is no longer valid player=${player.scoreboardName} camera=${currentCamera.uuid} targets=${targets.map { it.scoreboardName }}")
            cameraIndexes.remove(player.uuid)
            player.setCamera(player)
        }
        val target = selectedTarget(player, targets)
        if (target != null && player.getCamera() != target) {
            logger.info("[SVOEX][SPECTATOR] setCamera player=${player.scoreboardName} target=${target.scoreboardName} visibleTargets=${targets.map { it.scoreboardName }}")
            player.setCamera(target)
        } else if (target == null && player.getCamera() != player) {
            logger.info("[SVOEX][SPECTATOR] clearCamera player=${player.scoreboardName} visibleTargets=empty")
            player.setCamera(player)
        }
        sync(player)
    }

    fun sync(player: ServerPlayer) {
        if (!isExtractionActive()) {
            SvoexSpectatorNetwork.sendToPlayer(player, inactivePacket())
            return
        }
        val storage = SvoexPlayerStateStorage.data(player.server)
        val status = storage.get(player.uuid)
        if (status == null || status.state == SvoexPlayerLifeState.ALIVE) {
            SvoexSpectatorNetwork.sendToPlayer(player, inactivePacket())
            return
        }
        SvoexSpectatorNetwork.sendToPlayer(player, packetFor(player, status.state))
    }

    fun cycleCamera(player: ServerPlayer, direction: Int) {
        if (!isSpecialSpectator(player)) return
        val targets = visibleTargets(player)
        if (targets.isEmpty()) {
            player.setCamera(player)
            sync(player)
            return
        }
        val currentIndex = cameraIndexes[player.uuid]
            ?: targets.indexOfFirst { it.uuid == player.getCamera().uuid }.takeIf { it >= 0 }
            ?: 0
        val step = if (direction < 0) -1 else 1
        val nextIndex = Math.floorMod(currentIndex + step, targets.size)
        cameraIndexes[player.uuid] = nextIndex
        player.setCamera(targets[nextIndex])
        sync(player)
    }

    fun clearPlayer(playerUuid: UUID) {
        cameraIndexes.remove(playerUuid)
    }

    fun isPlayerAlive(serverPlayer: ServerPlayer): Boolean =
        SvoexPlayerStateStorage.data(serverPlayer.server).isAlive(serverPlayer.uuid)

    fun isPlayerAlive(server: net.minecraft.server.MinecraftServer, playerUuid: UUID): Boolean =
        SvoexPlayerStateStorage.data(server).isAlive(playerUuid)

    fun isSquadWiped(player: ServerPlayer, teamId: String?): Boolean {
        if (teamId == null) return false
        val current = currentExtractionGame() ?: return false
        val side = current.matchBootSpec?.roster?.sides?.firstOrNull { sameSquadId(it.id, teamId) } ?: return false
        val storage = SvoexPlayerStateStorage.data(player.server)
        val hasLivingOnline = side.players.any { playerId ->
            val online = player.server.playerList.getPlayer(playerId.uuid)
            online != null && storage.isAlive(playerId.uuid)
        }
        if (hasLivingOnline) return false
        return !SvoexDogTagReviveRegistry.data(player.server).hasRevivableTeamMember(teamId)
    }

    private fun visibleTargets(player: ServerPlayer): List<ServerPlayer> {
        val current = currentExtractionGame() ?: return emptyList()
        val roster = current.matchBootSpec?.roster ?: return emptyList()
        val ownTeamId = findSquadId(current, player.uuid) ?: return emptyList()
        val ownSquadWiped = isSquadWiped(player, ownTeamId)
        val candidateIds = if (ownSquadWiped) {
            roster.sides.flatMap { it.players }.map { it.uuid }
        } else {
            roster.sides.firstOrNull { sameSquadId(it.id, ownTeamId) }?.players?.map { it.uuid }.orEmpty()
        }
        val storage = SvoexPlayerStateStorage.data(player.server)
        return candidateIds
            .asSequence()
            .filter { it != player.uuid }
            .mapNotNull { player.server.playerList.getPlayer(it) }
            .filter { storage.isAlive(it.uuid) }
            .sortedBy { it.scoreboardName.lowercase() }
            .toList()
    }

    private fun selectedTarget(player: ServerPlayer, targets: List<ServerPlayer>): ServerPlayer? {
        if (targets.isEmpty()) {
            cameraIndexes.remove(player.uuid)
            return null
        }
        val currentIndex = cameraIndexes[player.uuid]
            ?: targets.indexOfFirst { it.uuid == player.getCamera().uuid }.takeIf { it >= 0 }
            ?: 0
        val normalized = currentIndex.coerceIn(0, targets.lastIndex)
        cameraIndexes[player.uuid] = normalized
        return targets[normalized]
    }

    private fun packetFor(player: ServerPlayer, lifeState: SvoexPlayerLifeState): SvoexSpectatorStatePacket {
        val current = currentExtractionGame()
        val roster = current?.matchBootSpec?.roster
        val target = player.getCamera() as? ServerPlayer
        val ownSide = current?.let { findSide(it, player.uuid) }
        val targetSide = current?.let { game -> target?.let { findSide(game, it.uuid) } }
        val alivePlayers = roster?.sides.orEmpty().sumOf { side ->
            side.players.count { playerId ->
                val online = player.server.playerList.getPlayer(playerId.uuid)
                online != null && SvoexPlayerStateStorage.data(player.server).isAlive(playerId.uuid)
            }
        }
        val totalPlayers = roster?.sides.orEmpty().sumOf { it.players.size }
        val aliveSquads = roster?.sides.orEmpty().count { side ->
            side.players.any { playerId ->
                val online = player.server.playerList.getPlayer(playerId.uuid)
                online != null && SvoexPlayerStateStorage.data(player.server).isAlive(playerId.uuid)
            }
        }
        val totalSquads = roster?.sides?.size ?: 0
        val remainingMillis = current?.let {
            (it.expectedEnd.toEpochMilliseconds() - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(0L)
        } ?: 0L
        val ownSquadId = ownSide?.id
        return SvoexSpectatorStatePacket(
            active = true,
            status = lifeState.name.lowercase(),
            targetName = target?.name?.string,
            targetSquadId = targetSide?.id,
            targetSquadName = targetSide?.displayName,
            ownSquadId = ownSquadId,
            ownSquadName = ownSide?.displayName,
            squadWiped = ownSquadId != null && isSquadWiped(player, ownSquadId),
            matchRemainingMillis = remainingMillis,
            alivePlayers = alivePlayers,
            totalPlayers = totalPlayers,
            aliveSquads = aliveSquads,
            totalSquads = totalSquads,
        )
    }

    private fun inactivePacket(): SvoexSpectatorStatePacket = SvoexSpectatorStatePacket(
        active = false,
        status = "alive",
        targetName = null,
        targetSquadId = null,
        targetSquadName = null,
        ownSquadId = null,
        ownSquadName = null,
        squadWiped = false,
        matchRemainingMillis = 0L,
        alivePlayers = 0,
        totalPlayers = 0,
        aliveSquads = 0,
        totalSquads = 0,
    )

    private fun isExtractionActive(): Boolean = currentExtractionGame() != null

    private fun currentExtractionGame(): OngoingGame? {
        val current = MatchRuntimeAccess.currentOrNull()?.state as? GameServerState.InGame ?: return null
        if (current.game.modeId != GameModeIds.EXTRACTION) return null
        return current.game
    }

    private fun findSide(game: OngoingGame, playerUuid: UUID): MatchSide? =
        game.matchBootSpec?.roster?.sides?.firstOrNull { side -> side.players.any { it.uuid == playerUuid } }

    private fun findSquadId(game: OngoingGame, playerUuid: UUID): String? = findSide(game, playerUuid)?.id

    private fun sameSquadId(left: String, right: String): Boolean =
        left == right || normalizedSquadId(left) == normalizedSquadId(right)

    private fun normalizedSquadId(value: String): String =
        TeamManager.extractionTeamName(value).removePrefix(TeamManager.EXTRACTION_TEAM_PREFIX)
}
