package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.GameType
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionDeathCardStatus
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.shared.models.SvoTeam

/** Owns SVOEX player preparation, reconnect, death and logout lifecycle rules. */
class SvoexPlayerLifecycleUseCase(
    private val logger: Logger,
    private val teams: TeamManager,
    private val spectator: SvoexSpectatorUseCase,
    private val kits: SvoexKitUseCase,
    private val deathCards: SvoexDeathCardUseCase,
    private val dogTags: SvoexDogTagItemUseCase,
    private val squadNotifier: SvoexSquadNotifierUseCase,
    private val squads: SvoexSquads,
    private val stateProvider: () -> GameServerState,
    private val tickCounter: () -> Int,
    private val updateExtractionState: ((ExtractionMatchState) -> ExtractionMatchState) -> Unit,
) {
    fun prepare(player: ServerPlayer, extractionState: ExtractionMatchState) {
        player.heal(20.0f)
        player.foodData.foodLevel = 20
        player.removeAllEffects()

        val squadId = teams.addPlayerToExtractionSquad(player, extractionState.roster)
        val status = extractionState.playerStatuses[player.uuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (status != ExtractionPlayerStatus.ALIVE) {
            teams.addPlayerToTeam(player, SvoTeam.Spectators)
            setManagedGameMode(player, GameType.SPECTATOR)
            spectator.enforce(player, extractionState, tickCounter())
            logger.info("[SVOEX] Player entered spectator state player=${player.uuid} reason=status_$status")
            return
        }

        player.setCamera(player)
        spectator.clearPlayerState(player)
        setManagedGameMode(player, GameType.SURVIVAL)
        if (squadId != null) {
            logger.info("[SVOEX] Player assigned to extraction squad playerUuid=${player.uuid} squadId=$squadId")
        } else if (squads.isObserver(player, extractionState) || extractionState.roster.spectators.any { it.uuid == player.uuid }) {
            teams.addPlayerToExtractionObservers(player)
            teams.addPlayerToTeam(player, SvoTeam.Spectators)
            setManagedGameMode(player, GameType.SPECTATOR)
            player.setCamera(player)
            spectator.clearTarget(player)
            return
        }

        kits.giveStartKitIfNeeded(player, extractionState)
    }

    fun handleJoin(player: ServerPlayer) {
        val extractionState = (stateProvider() as? GameServerState.InGame)?.extractionState ?: return
        val key = player.uuid.toString()
        if ((extractionState.playerStatuses[key] ?: ExtractionPlayerStatus.ALIVE) != ExtractionPlayerStatus.OFFLINE) return

        val activeCard = extractionState.deathCards.values.firstOrNull { card ->
            card.ownerPlayerUuid == key &&
                card.reviveable &&
                card.status != ExtractionDeathCardStatus.REVIVED &&
                card.status != ExtractionDeathCardStatus.CONFIRMED
        }
        if (activeCard == null) {
            updateExtractionState { current ->
                current.copy(playerStatuses = current.playerStatuses + (key to ExtractionPlayerStatus.CONFIRMED))
            }
            logger.info("[SVOEX] Offline player rejoined without active revive card player=$key status=confirmed")
            return
        }

        updateExtractionState { current ->
            current.copy(playerStatuses = current.playerStatuses + (key to ExtractionPlayerStatus.DOWN))
        }
        activeCard.ownerSquadId?.let { squadId ->
            squadNotifier.notify(
                squadId,
                extractionState,
                chat = "[SVOEX] Offline squadmate reconnected. Dog tag is still required for revive.",
                title = "Squadmate reconnected",
                subtitle = "Revive dog tag remains active",
            )
        }
        logger.info("[SVOEX] Offline player rejoined as down player=$key deathId=${activeCard.deathId}")
    }

    fun handleDeath(player: ServerPlayer) {
        val extraction = (stateProvider() as? GameServerState.InGame)?.extractionState ?: return
        val key = player.uuid.toString()
        val oldStatus = extraction.playerStatuses[key] ?: ExtractionPlayerStatus.ALIVE
        if (oldStatus != ExtractionPlayerStatus.ALIVE) return
        val deathCard = deathCards.create(player.uuid, extraction, offline = false)
        val dogTag = dogTags.createStack(deathCard)
        val cardsDroppedByCarrier = deathCards.markCarrierCardsDropped(extraction, key)
        deathCards.dropCarriedDogTagsFromInventory(player)

        updateExtractionState { state ->
            state.copy(
                playerStatuses = state.playerStatuses + (key to ExtractionPlayerStatus.DOWN),
                deathCards = state.deathCards + cardsDroppedByCarrier + (deathCard.deathId to deathCard),
            )
        }
        deathCards.dropDogTag(player.serverLevel(), player.x, player.y, player.z, dogTag)
        deathCard.ownerSquadId?.let { squadId ->
            squadNotifier.notify(
                squadId,
                extraction,
                chat = "[SVOEX] Squadmate down. Recover the dog tag for revive.",
                title = if (deathCard.kind == "squad_wipe") "Squad wiped" else "Squadmate down",
                subtitle = if (deathCard.reviveable) "Dog tag dropped" else "Bounty tag dropped",
            )
        }
        logger.info("[SVOEX] Death card dropped deathId=${deathCard.deathId} owner=$key squad=${deathCard.ownerSquadId ?: "-"} kind=${deathCard.kind} score=${deathCard.scoreValue}")
        logger.info("[SVOEX] Player entered spectator state player=${player.uuid} reason=death")
    }

    fun handleLogout(player: ServerPlayer) {
        val extraction = (stateProvider() as? GameServerState.InGame)?.extractionState ?: return
        val key = player.uuid.toString()
        val oldStatus = extraction.playerStatuses[key] ?: ExtractionPlayerStatus.ALIVE
        if (oldStatus == ExtractionPlayerStatus.DOWN) {
            updateExtractionState { state ->
                val cached = squads.cachePlayerTeam(player, state)
                cached.copy(playerStatuses = cached.playerStatuses + (key to ExtractionPlayerStatus.OFFLINE))
            }
            squads.squadIdOf(player, extraction)?.let { squadId ->
                squadNotifier.notify(
                    squadId,
                    extraction,
                    chat = "[SVOEX] Downed squadmate disconnected. Existing dog tag remains valid for revive after reconnect.",
                    title = "Squadmate offline",
                    subtitle = "Dog tag remains in play",
                )
            }
            logger.info("[SVOEX] Downed player marked offline player=$key")
            return
        }
        if (oldStatus != ExtractionPlayerStatus.ALIVE) return
        val deathCard = deathCards.create(player.uuid, extraction, offline = true)
        val dogTag = dogTags.createStack(deathCard)
        val cardsDroppedByCarrier = deathCards.markCarrierCardsDropped(extraction, key)
        deathCards.dropCarriedDogTagsFromInventory(player)
        updateExtractionState { state ->
            val cached = squads.cachePlayerTeam(player, state)
            cached.copy(
                playerStatuses = cached.playerStatuses + (key to ExtractionPlayerStatus.OFFLINE),
                deathCards = cached.deathCards + cardsDroppedByCarrier + (deathCard.deathId to deathCard),
            )
        }
        deathCards.dropDogTag(player.serverLevel(), player.x, player.y, player.z, dogTag)
        deathCard.ownerSquadId?.let { squadId ->
            squadNotifier.notify(
                squadId,
                extraction,
                chat = "[SVOEX] Squadmate disconnected. Offline dog tag dropped and can be revived after reconnect.",
                title = if (deathCard.kind == "squad_wipe") "Squad wiped" else "Squadmate offline",
                subtitle = if (deathCard.reviveable) "Recover dog tag" else "Bounty tag dropped",
            )
        }
        logger.info("[SVOEX] Offline death card dropped deathId=${deathCard.deathId} owner=$key squad=${deathCard.ownerSquadId ?: "-"}")
    }

    private fun setManagedGameMode(player: ServerPlayer, gameType: GameType) {
        if (!player.server.playerList.isOp(player.gameProfile) && !player.hasPermissions(2)) {
            player.setGameMode(gameType)
        }
    }

}
