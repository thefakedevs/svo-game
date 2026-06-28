package ru.lavafrai.svogame.gameMod.svoex.usecases

import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionDeathCardStatus
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import java.util.UUID

/** Applies terminal revive/bounty effects after the coordinator has completed a channel. */
internal class SvoexChannelOutcomeUseCase(
    private val server: MinecraftServer,
    private val logger: Logger,
    private val squadNotifier: SvoexSquadNotifierUseCase,
    private val participants: SvoexChannelParticipants,
    private val deathCards: SvoexDeathCardUseCase,
    private val stateProvider: () -> GameServerState,
    private val updateExtractionState: ((ExtractionMatchState) -> ExtractionMatchState) -> Unit,
    private val prepareRevivedPlayer: (ServerPlayer, ExtractionMatchState) -> Unit,
    private val prepareConfirmedOwner: (ServerPlayer, ExtractionMatchState, Int) -> Unit,
    private val isReviveAllowedInPhase: (ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase) -> Boolean,
) {
    fun complete(channel: SvoexChannel, tickCounter: Int): SvoexChannelCompletion = when (channel.action) {
        SvoexChannelAction.REVIVE -> completeRevive(channel)
        SvoexChannelAction.BOUNTY -> completeBounty(channel, tickCounter)
    }

    private fun completeRevive(channel: SvoexChannel): SvoexChannelCompletion {
        val extraction = (stateProvider() as? GameServerState.InGame)?.extractionState
            ?: return SvoexChannelCompletion.Cancel("revive_target_unavailable")
        if (!isReviveAllowedInPhase(extraction.phase)) return SvoexChannelCompletion.Cancel("revive_phase_closed")

        val card = extraction.deathCards[channel.deathId]
            ?: return SvoexChannelCompletion.Cancel("revive_target_unavailable")
        val ownerUuid = channel.ownerUuid
            ?: card.ownerPlayerUuid?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return SvoexChannelCompletion.Cancel("revive_target_unavailable")
        val ownerStatus = extraction.playerStatuses[ownerUuid.toString()] ?: ExtractionPlayerStatus.ALIVE
        if (card.status != ExtractionDeathCardStatus.UNRESOLVED || !card.reviveable || ownerStatus == ExtractionPlayerStatus.ALIVE || ownerStatus == ExtractionPlayerStatus.CONFIRMED) {
            return SvoexChannelCompletion.Cancel("revive_target_unavailable")
        }

        updateExtractionState { current ->
            current.copy(
                playerStatuses = current.playerStatuses + (ownerUuid.toString() to ExtractionPlayerStatus.ALIVE),
                deathCards = current.deathCards + (card.deathId to card.copy(
                    status = ExtractionDeathCardStatus.REVIVED,
                )),
            )
        }
        val discardedTags = deathCards.discardDogTags(card.deathId)
        val owner = server.playerList.getPlayer(ownerUuid)
        if (owner != null) {
            prepareRevivedPlayer(owner, extraction)
            participants.teleportRevivedPlayer(owner, channel)
            owner.heal(8.0f)
            owner.sendSystemMessage(Component.literal("[SVOEX] You were revived by your squad."))
        }
        server.getLevel(channel.levelKey)?.playSound(null, channel.x, channel.y, channel.z, SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.8f, 1.0f)
        squadNotifier.notify(
            channel.actorSquadId, extraction,
            chat = "[SVOEX] Squadmate revived at beacon ${channel.indexedBlockId}.",
            title = "Revive complete",
            subtitle = "Squadmate returned at ${channel.indexedBlockId}",
        )
        logger.info("[SVOEX] Revive completed deathId=${card.deathId} owner=$ownerUuid actor=${channel.actorUuid} indexedBlockId=${channel.indexedBlockId} ownerOnline=${owner != null} discardedTags=$discardedTags")
        return SvoexChannelCompletion.Completed
    }

    private fun completeBounty(channel: SvoexChannel, tickCounter: Int): SvoexChannelCompletion {
        val extraction = (stateProvider() as? GameServerState.InGame)?.extractionState
            ?: return SvoexChannelCompletion.Cancel("bounty_state_missing")
        val card = extraction.deathCards[channel.deathId]
            ?: return SvoexChannelCompletion.Cancel("bounty_card_missing")
        if (card.status != ExtractionDeathCardStatus.UNRESOLVED) return SvoexChannelCompletion.Cancel("bounty_card_resolved")

        updateExtractionState { current ->
            val ownerStatus = card.ownerPlayerUuid?.let { ownerUuid ->
                current.playerStatuses + (ownerUuid to ExtractionPlayerStatus.CONFIRMED)
            } ?: current.playerStatuses
            current.copy(
                playerStatuses = ownerStatus,
                score = current.score + (channel.actorSquadId to ((current.score[channel.actorSquadId] ?: 0) + card.scoreValue)),
                deathCards = current.deathCards + (card.deathId to card.copy(
                    status = ExtractionDeathCardStatus.CONFIRMED,
                )),
            )
        }
        val discardedTags = deathCards.discardDogTags(card.deathId)
        card.ownerPlayerUuid
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?.let(server.playerList::getPlayer)
            ?.let { owner ->
                val updated = (stateProvider() as? GameServerState.InGame)?.extractionState ?: extraction
                prepareConfirmedOwner(owner, updated, tickCounter)
            }

        server.getLevel(channel.levelKey)?.playSound(null, channel.x, channel.y, channel.z, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.8f, 1.0f)
        squadNotifier.notify(
            channel.actorSquadId, extraction,
            chat = "[SVOEX] Bounty confirmed at ${channel.indexedBlockId}: +${card.scoreValue}.",
            title = "Bounty confirmed",
            subtitle = "+${card.scoreValue} squad score",
        )
        card.ownerSquadId
            ?.takeIf { it != channel.actorSquadId }
            ?.let { ownerSquad ->
                squadNotifier.notify(
                    ownerSquad, extraction,
                    chat = "[SVOEX] Squad dog tag confirmed by enemy. Revive is no longer available.",
                    title = "Dog tag confirmed",
                    subtitle = "Revive unavailable",
                )
            }
        logger.info("[SVOEX] Bounty completed deathId=${card.deathId} squad=${channel.actorSquadId} actor=${channel.actorUuid} scoreAdded=${card.scoreValue} indexedBlockId=${channel.indexedBlockId} discardedTags=$discardedTags")
        return SvoexChannelCompletion.Completed
    }
}
