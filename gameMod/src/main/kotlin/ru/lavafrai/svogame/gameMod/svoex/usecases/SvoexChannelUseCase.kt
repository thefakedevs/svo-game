package ru.lavafrai.svogame.gameMod.svoex.usecases

import kotlinx.datetime.Clock
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.item.ItemStack
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.common.config.ServerConfig
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockRef
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionDeathCardState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionDeathCardStatus
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPlayerStatus
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class SvoexChannelAction {
    REVIVE,
    BOUNTY,
}

/** Owns SVOEX revive/bounty channel state, validation, completion and presentation orchestration. */
class SvoexChannelUseCase(
    private val server: MinecraftServer,
    private val config: ServerConfig,
    private val logger: Logger,
    private val presentation: SvoexChannelPresentationUseCase,
    private val deathCards: SvoexDeathCardUseCase,
    private val squadNotifier: SvoexSquadNotifierUseCase,
    private val squads: SvoexSquads,
    private val stateProvider: () -> GameServerState,
    private val updateExtractionState: ((ExtractionMatchState) -> ExtractionMatchState) -> Unit,
    private val prepareRevivedPlayer: (ServerPlayer, ExtractionMatchState) -> Unit,
    private val prepareConfirmedOwner: (ServerPlayer, ExtractionMatchState, Int) -> Unit,
) {
    private val channels = ConcurrentHashMap<String, SvoexChannel>()
    private val participants = SvoexChannelParticipants(server, logger, squads)
    private val outcome = SvoexChannelOutcomeUseCase(
        server = server,
        logger = logger,
        squadNotifier = squadNotifier,
        participants = participants,
        deathCards = deathCards,
        squads = squads,
        stateProvider = stateProvider,
        updateExtractionState = updateExtractionState,
        prepareRevivedPlayer = prepareRevivedPlayer,
        prepareConfirmedOwner = prepareConfirmedOwner,
        isReviveAllowedInPhase = ::isReviveAllowedInPhase,
    )

    fun tick(tickCounter: Int) {
        if (channels.isEmpty()) return
        val extraction = (stateProvider() as? GameServerState.InGame)?.extractionState
        val now = Clock.System.now().toEpochMilliseconds()

        channels.values.toList().forEach { channel ->
            val actor = server.playerList.getPlayer(channel.actorUuid)
            if (channel.action == SvoexChannelAction.REVIVE && extraction != null && !isReviveAllowedInPhase(extraction.phase)) {
                cancel(channel, "revive_phase_closed")
                return@forEach
            }
            if (actor?.isShiftKeyDown == true) {
                cancel(channel, "shift_cancel")
                return@forEach
            }
            if (participants.holdingPlayers(channel, extraction).isEmpty()) {
                cancel(channel, "squad_left_radius")
                return@forEach
            }
            if (now >= channel.endsAtEpochMillis) {
                complete(channel, tickCounter)
                return@forEach
            }

            val total = (channel.endsAtEpochMillis - channel.startedAtEpochMillis).coerceAtLeast(1L)
            val elapsed = (now - channel.startedAtEpochMillis).coerceAtLeast(0L)
            presentation.render(
                channelId = channel.id,
                actionLabel = channel.action.name.lowercase(),
                progress = (elapsed.toDouble() / total.toDouble()).coerceIn(0.0, 1.0).toFloat(),
                remainingMillis = channel.endsAtEpochMillis - now,
                players = participants.bossPlayers(channel, extraction),
                level = server.getLevel(channel.levelKey),
                x = channel.x,
                y = channel.y,
                z = channel.z,
                tickCounter = tickCounter,
            )
        }
    }

    fun start(
        action: SvoexChannelAction,
        player: ServerPlayer,
        stack: ItemStack,
        card: ExtractionDeathCardState,
        dogTagData: DogTagData,
        actorSquad: String,
        ownerUuid: UUID?,
        blockRef: SvoexIndexedBlockRef,
    ): Boolean {
        val extraction = (stateProvider() as? GameServerState.InGame)?.extractionState

        if (card.status == ExtractionDeathCardStatus.CONFIRMED || card.status == ExtractionDeathCardStatus.REVIVED) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is already resolved."))
            logger.info("[SVOEX] Channel rejected reason=card_resolved action=$action deathId=${card.deathId} actor=${player.uuid}")
            return true
        }
        if (action == SvoexChannelAction.REVIVE && extraction != null && !isReviveAllowedInPhase(extraction.phase)) {
            player.sendSystemMessage(Component.literal("[SVOEX] Revive is unavailable during ${extraction.phase}."))
            logger.info("[SVOEX] Channel rejected reason=revive_phase_closed phase=${extraction.phase} deathId=${card.deathId} actor=${player.uuid}")
            return true
        }

        val level = player.serverLevel()
        val channelId = card.deathId
        val durationSeconds = when (action) {
            SvoexChannelAction.REVIVE -> config.extraction.reviveChannelSeconds
            SvoexChannelAction.BOUNTY -> config.extraction.bountyChannelSeconds
        }.coerceAtLeast(1L)
        val now = Clock.System.now().toEpochMilliseconds()

        val pos = blockRef.pos
        val channel = SvoexChannel(
            id = channelId,
            action = action,
            indexedBlockId = blockRef.id,
            deathId = card.deathId,
            actorUuid = player.uuid,
            actorSquadId = actorSquad,
            ownerUuid = ownerUuid,
            dogTagData = dogTagData,
            startedAtEpochMillis = now,
            endsAtEpochMillis = now + durationSeconds * 1000L,
            radius = config.extraction.channelRadius.coerceAtLeast(1.0),
            levelKey = level.dimension(),
            x = pos.x.toDouble() + 0.5,
            y = pos.y.toDouble() + 0.5,
            z = pos.z.toDouble() + 0.5,
        )

        if (channels.putIfAbsent(channelId, channel) != null) {
            player.sendSystemMessage(Component.literal("[SVOEX] This dog tag is already being processed."))
            logger.info("[SVOEX] Channel rejected reason=already_active action=$action deathId=${card.deathId} actor=${player.uuid}")
            return true
        }
        stack.shrink(1)

        level.playSound(null, channel.x, channel.y, channel.z, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 0.8f, 1.0f)
        player.sendSystemMessage(Component.literal(startMessage(action)))
        (stateProvider() as? GameServerState.InGame)?.extractionState?.let { currentExtraction ->
            squadNotifier.notify(
                actorSquad,
                currentExtraction,
                chat = startSquadMessage(action, blockRef.id),
                title = startTitle(action),
                subtitle = "Hold position ${durationSeconds}s",
            )
        }
        logger.info(
            "[SVOEX] ${action.name.lowercase()} channel started indexedBlockId=${blockRef.id} player=${player.uuid} deathId=${card.deathId} duration=${durationSeconds}s radius=${channel.radius}"
        )
        return true
    }

    fun clear(reason: String, dropTag: Boolean = true) {
        channels.values.toList().forEach { channel -> cancel(channel, reason, dropTag = dropTag) }
    }

    fun clear(action: SvoexChannelAction, reason: String) {
        channels.values.filter { it.action == action }.toList().forEach { channel ->
            cancel(channel, reason, dropTag = true)
        }
    }

    fun isReviveAllowedInPhase(phase: ExtractionPhase): Boolean {
        return phase == ExtractionPhase.ACTIVE || phase == ExtractionPhase.ESCALATION
    }

    private fun cancel(channel: SvoexChannel, reason: String, dropTag: Boolean = true) {
        if (channels.remove(channel.id) == null) return
        presentation.clear(channel.id)
        val level = server.getLevel(channel.levelKey)
        val currentExtraction = (stateProvider() as? GameServerState.InGame)?.extractionState
        val card = currentExtraction?.deathCards?.get(channel.deathId)
        if (dropTag && level != null && card?.status == ExtractionDeathCardStatus.UNRESOLVED) {
            deathCards.dropDogTag(level, channel.x, channel.y, channel.z, deathCards.createDogTag(channel.dogTagData))
        }
        server.playerList.getPlayer(channel.actorUuid)?.sendSystemMessage(
            Component.literal("[SVOEX] ${channel.action.name.lowercase()} channel cancelled: $reason.")
        )
        currentExtraction?.let { extraction ->
            squadNotifier.notify(
                channel.actorSquadId,
                extraction,
                chat = "[SVOEX] ${channel.action.name.lowercase()} channel cancelled at ${channel.indexedBlockId}: $reason.",
                title = "${channel.action.name.lowercase().replaceFirstChar { it.uppercase() }} cancelled",
                subtitle = reason,
            )
        }
        logger.info("[SVOEX] ${channel.action.name.lowercase()} channel cancelled deathId=${channel.deathId} actor=${channel.actorUuid} reason=$reason dropTag=$dropTag")
    }

    private fun complete(channel: SvoexChannel, tickCounter: Int) {
        when (val result = outcome.complete(channel, tickCounter)) {
            SvoexChannelCompletion.Completed -> {
                if (channels.remove(channel.id) != null) presentation.clear(channel.id)
            }
            is SvoexChannelCompletion.Cancel -> cancel(channel, result.reason)
        }
    }

    private fun startMessage(action: SvoexChannelAction): String {
        return when (action) {
            SvoexChannelAction.REVIVE -> "[SVOEX] Revive channel started. Hold position."
            SvoexChannelAction.BOUNTY -> "[SVOEX] Bounty upload started. Hold position."
        }
    }

    private fun startSquadMessage(action: SvoexChannelAction, indexedBlockId: String): String {
        return when (action) {
            SvoexChannelAction.REVIVE -> "[SVOEX] Revive channel started at $indexedBlockId. Cover the beacon."
            SvoexChannelAction.BOUNTY -> "[SVOEX] Bounty upload started at $indexedBlockId. Hold the terminal."
        }
    }

    private fun startTitle(action: SvoexChannelAction): String {
        return when (action) {
            SvoexChannelAction.REVIVE -> "Revive started"
            SvoexChannelAction.BOUNTY -> "Bounty upload"
        }
    }
}
