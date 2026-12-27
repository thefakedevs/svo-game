package ru.lavafrai.svogame.gameMod.svoex.usecases

import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleOptions
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.BossEvent
import net.minecraft.world.level.GameRules
import org.slf4j.Logger
import ru.lavafrai.svogame.gameMod.common.config.ExtractionSettings
import ru.lavafrai.svogame.gameMod.indexed.IndexedBlocks
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.data.TeamManager
import ru.lavafrai.svogame.gameMod.shared.data.withGame
import ru.lavafrai.svogame.gameMod.shared.platform.ServerBossBarRegistry
import ru.lavafrai.svogame.gameMod.svoex.indexed.SvoexIndexedBlockType
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionMatchState
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionPhase
import ru.lavafrai.svogame.gameMod.svoex.model.ExtractionZoneRef
import ru.lavafrai.svogame.gameMod.svoex.model.extractionState
import ru.lavafrai.svogame.gameMod.svoex.model.withExtractionState
import ru.lavafrai.svogame.gameMod.svoex.state.SvoexPlayerStateStorage
import ru.lavafrai.svogame.shared.models.MapInfoResult
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import ru.lavafrai.svogame.shared.models.requests.PrepareGameRequest
import java.util.UUID
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

class ExtractionMatchRuntimeCoordinator(
    private val logger: Logger,
    private val teams: TeamManager,
    private val settings: ExtractionSettings,
) {
    private val preparation = ExtractionMatchPreparationUseCase(settings)
    private val phaseBossBars = ServerBossBarRegistry()
    private var lastBossbarSecond: Long = Long.MIN_VALUE
    private val lastEvacuationPresence = mutableMapOf<UUID, Boolean>()

    fun prepare(request: PrepareGameRequest, now: Instant, mapInfo: MapInfoResult.Success): PreparedExtractionMatch =
        preparation.prepare(request, now, mapInfo)

    fun prepareWorld(current: GameServerState.InGame) {
        val roster = current.game.matchBootSpec?.roster ?: run {
            logger.info("[SVOEX][PHASE] Empty Extraction world preparation skipped: roster is missing gameId=${current.game.gameId}")
            return
        }
        teams.server.overworld().gameRules.getRule(GameRules.RULE_DO_IMMEDIATE_RESPAWN).set(true, teams.server)
        SvoexPlayerStateStorage.data(teams.server).clearAll()
        teams.prepareExtractionSquads(roster)
        logger.info("[SVOEX][PHASE] Prepared Extraction scoreboard teams sides=${roster.sides.size} spectators=${roster.spectators.size} gameId=${current.game.gameId}")
    }

    fun prepareExistingPlayer(player: ServerPlayer, game: OngoingGame) {
        val roster = game.matchBootSpec?.roster ?: run {
            logger.info("[SVOEX][PHASE] Empty Extraction player preparation skipped: roster is missing player=${player.scoreboardName} gameId=${game.gameId}")
            return
        }
        teams.prepareExtractionPlayer(player, roster)
    }

    fun schedule(current: GameServerState.InGame) {
        val snapshot = phaseSnapshot(current, Clock.System.now())
        logger.info("[SVOEX][PHASE] Scheduled extraction phase runtime gameId=${current.game.gameId} phase=${snapshot?.phase} endsAt=${snapshot?.endsAt}")
    }

    fun tick(current: GameServerState.InGame, now: Instant = Clock.System.now()): ExtractionPhaseTickResult {
        val state = current.extractionState ?: ExtractionMatchState()
        val normalized = normalizeState(current, state, now)
        if (normalized != current) {
            logger.info("[SVOEX][PHASE] Normalized extraction phase state phase=${normalized.extractionState?.phase} gameId=${current.game.gameId}")
            return ExtractionPhaseTickResult(nextState = normalized)
        }

        val phaseState = normalized.extractionState ?: return ExtractionPhaseTickResult()
        val ensured = ensureEvacuationZones(normalized, phaseState)
        if (ensured != normalized) return ExtractionPhaseTickResult(nextState = ensured)
        val ensuredState = ensured.extractionState ?: phaseState

        renderPhaseBossBar(ensured, ensuredState, now)
        tickEvacuationPresence(ensured, ensuredState)
        tickEvacuationZoneEffects(ensuredState)

        val endsAt = ensuredState.phaseEndsAt ?: return ExtractionPhaseTickResult()
        if (now < endsAt) return ExtractionPhaseTickResult()

        val next = nextPhase(ensuredState.phase)
        if (next == null) {
            val resultState = finalizeEvacuation(ensured)
            phaseBossBars.clearAll()
            logger.info("[SVOEX][EVAC] Phase ${ensuredState.phase} completed; finishing extraction match gameId=${current.game.gameId} evacuated=${resultState.extractionState?.evacuatedPlayers}")
            return ExtractionPhaseTickResult(nextState = resultState, finishMatch = true)
        }

        val nextState = transitionToPhase(ensured, next, now)
        logger.info("[SVOEX][PHASE] Auto phase transition old=${ensuredState.phase} new=$next gameId=${current.game.gameId}")
        return ExtractionPhaseTickResult(nextState = nextState)
    }

    fun skipPhase(current: GameServerState.InGame, now: Instant = Clock.System.now()): ExtractionPhaseSkipResult {
        val normalized = normalizeState(current, current.extractionState ?: ExtractionMatchState(), now)
        val ensured = ensureEvacuationZones(normalized, normalized.extractionState ?: ExtractionMatchState())
        val phaseState = ensured.extractionState ?: ExtractionMatchState()
        val old = phaseState.phase
        val next = nextPhase(old)
        if (next == null) {
            val resultState = finalizeEvacuation(ensured)
            phaseBossBars.clearAll()
            logger.info("[SVOEX][EVAC] Manual skip old=$old -> finish gameId=${current.game.gameId} evacuated=${resultState.extractionState?.evacuatedPlayers}")
            return ExtractionPhaseSkipResult(oldPhase = old, newPhase = null, nextState = resultState, finishMatch = true)
        }
        val nextState = transitionToPhase(ensured, next, now)
        logger.info("[SVOEX][PHASE] Manual skip old=$old new=$next gameId=${current.game.gameId}")
        return ExtractionPhaseSkipResult(oldPhase = old, newPhase = next, nextState = nextState, finishMatch = false)
    }

    fun phaseSnapshot(current: GameServerState.InGame, now: Instant = Clock.System.now()): ExtractionPhaseSnapshot? {
        val state = current.extractionState ?: return null
        val startedAt = state.phaseStartedAt ?: current.game.startTime
        val endsAt = state.phaseEndsAt ?: (startedAt + phaseDuration(state.phase))
        val totalMillis = (endsAt.toEpochMilliseconds() - startedAt.toEpochMilliseconds()).coerceAtLeast(1L)
        val remainingMillis = (endsAt.toEpochMilliseconds() - now.toEpochMilliseconds()).coerceAtLeast(0L)
        return ExtractionPhaseSnapshot(
            phase = state.phase,
            startedAt = startedAt,
            endsAt = endsAt,
            remainingMillis = remainingMillis,
            totalMillis = totalMillis,
            selectedEvacuationZones = state.selectedEvacuationZones,
            evacuatedPlayers = state.evacuatedPlayers,
        )
    }

    fun cancel() {
        phaseBossBars.clearAll()
        lastBossbarSecond = Long.MIN_VALUE
        lastEvacuationPresence.clear()
    }

    private fun normalizeState(current: GameServerState.InGame, state: ExtractionMatchState, now: Instant): GameServerState.InGame {
        if (state.phaseStartedAt != null && state.phaseEndsAt != null && state.schemaVersion >= 3) return current
        val startedAt = state.phaseStartedAt ?: current.game.startTime
        val endsAt = state.phaseEndsAt ?: (startedAt + phaseDuration(state.phase))
        val normalizedState = state.copy(
            schemaVersion = 3,
            phaseStartedAt = startedAt,
            phaseEndsAt = endsAt,
        )
        val adjustedGame = current.game.copy(expectedEnd = expectedMatchEnd(state.phase, now))
        return current.withGame(adjustedGame).withExtractionState(normalizedState)
    }

    private fun transitionToPhase(current: GameServerState.InGame, phase: ExtractionPhase, now: Instant): GameServerState.InGame {
        val endsAt = now + phaseDuration(phase)
        val selectedZones = if (phase == ExtractionPhase.EVACUATION) selectEvacuationZones(current) else emptyList()
        val phaseState = ExtractionMatchState(
            phase = phase,
            phaseStartedAt = now,
            phaseEndsAt = endsAt,
            selectedEvacuationZones = selectedZones,
            evacuatedPlayers = emptyList(),
        )
        val adjustedGame = current.game.copy(expectedEnd = expectedMatchEnd(phase, now))
        lastBossbarSecond = Long.MIN_VALUE
        lastEvacuationPresence.clear()
        playPhaseTransitionEffects(phase, selectedZones)
        if (phase == ExtractionPhase.EVACUATION) {
            logger.info("[SVOEX][EVAC] Evacuation phase started selectedZones=${selectedZones.joinToString { it.key }} radius=${settings.evacuationRadius}")
            teams.server.playerList.players.forEach { player ->
                player.sendSystemMessage(Component.translatable("svoex.evacuation.started", selectedZones.size, formatZoneList(selectedZones)))
            }
        }
        return current.withGame(adjustedGame).withExtractionState(phaseState)
    }

    private fun ensureEvacuationZones(current: GameServerState.InGame, state: ExtractionMatchState): GameServerState.InGame {
        if (state.phase != ExtractionPhase.EVACUATION || state.selectedEvacuationZones.isNotEmpty()) return current
        val selected = selectEvacuationZones(current)
        logger.info("[SVOEX][EVAC] Restored/normalized evacuation zones selectedZones=${selected.joinToString { it.key }}")
        return current.withExtractionState(state.copy(schemaVersion = 3, selectedEvacuationZones = selected))
    }

    private fun selectEvacuationZones(current: GameServerState.InGame): List<ExtractionZoneRef> {
        val allZones = IndexedBlocks.entries(teams.server)
            .filter { it.type == SvoexIndexedBlockType.EXTRACTION_ZONE_MARKER.id }
            .map { ExtractionZoneRef(it.dimension, it.pos.x, it.pos.y, it.pos.z) }
            .distinctBy { it.key }
        val count = settings.evacuationActiveZones.coerceAtLeast(1)
        if (allZones.size < count) {
            logger.warn("[SVOEX][EVAC] Too few extraction zones indexed available=${allZones.size} requested=$count zones=${allZones.joinToString { it.key }}")
        }
        val seed = current.game.gameId.mostSignificantBits xor current.game.gameId.leastSignificantBits
        return allZones.shuffled(Random(seed)).take(count)
    }

    private fun tickEvacuationPresence(current: GameServerState.InGame, state: ExtractionMatchState) {
        if (state.phase != ExtractionPhase.EVACUATION) return
        current.game.matchBootSpec?.roster?.sides.orEmpty().flatMap { it.players }.forEach { playerId ->
            val player = teams.server.playerList.getPlayer(playerId.uuid) ?: return@forEach
            val inZone = isEvacuationEligible(player, state)
            val previous = lastEvacuationPresence.put(player.uuid, inZone)
            if (previous != inZone) {
                logger.info("[SVOEX][EVAC] Player evacuation status changed player=${player.scoreboardName} uuid=${player.uuid} inZone=$inZone pos=${posSummary(player.blockPosition())}")
                player.displayClientMessage(
                    Component.translatable(if (inZone) "svoex.evacuation.status.in_zone" else "svoex.evacuation.status.out_of_zone"),
                    true,
                )
                playEvacuationPresenceEffect(player, inZone)
            }
        }
    }

    private fun finalizeEvacuation(current: GameServerState.InGame): GameServerState.InGame {
        val state = current.extractionState ?: ExtractionMatchState(phase = ExtractionPhase.EVACUATION)
        val playerStorage = SvoexPlayerStateStorage.data(teams.server)
        val rosterPlayers = current.game.matchBootSpec?.roster?.sides.orEmpty().flatMap { it.players }
        val evacuated = mutableListOf<UUID>()
        val notEvacuated = mutableListOf<UUID>()
        val eliminated = mutableListOf<UUID>()
        rosterPlayers.forEach { playerId ->
            val player = teams.server.playerList.getPlayer(playerId.uuid)
            val alive = playerStorage.isAlive(playerId.uuid)
            if (!alive) {
                eliminated += playerId.uuid
                player?.sendSystemMessage(Component.translatable("svoex.evacuation.result.eliminated"))
                player?.let { playEvacuationResultEffect(it, success = false, eliminated = true) }
                return@forEach
            }
            if (player != null && isEvacuationEligible(player, state)) {
                evacuated += playerId.uuid
                player.sendSystemMessage(Component.translatable("svoex.evacuation.result.evacuated"))
                playEvacuationResultEffect(player, success = true, eliminated = false)
            } else {
                notEvacuated += playerId.uuid
                player?.sendSystemMessage(Component.translatable("svoex.evacuation.result.not_evacuated"))
                player?.let { playEvacuationResultEffect(it, success = false, eliminated = false) }
            }
        }
        val resultState = state.copy(schemaVersion = 3, evacuatedPlayers = evacuated.distinct())
        logger.info(
            "[SVOEX][EVAC] Finalized evacuation zones=${state.selectedEvacuationZones.joinToString { it.key }} " +
                "evacuated=$evacuated notEvacuated=$notEvacuated eliminated=$eliminated"
        )
        return current.withExtractionState(resultState)
    }

    private fun isEvacuationEligible(player: ServerPlayer, state: ExtractionMatchState): Boolean {
        if (!SvoexPlayerStateStorage.data(player.server).isAlive(player.uuid)) return false
        return nearestEvacuationZoneDistance(player, state) != null
    }

    private fun nearestEvacuationZoneDistance(player: ServerPlayer, state: ExtractionMatchState): Double? {
        val playerDimension = (player.level() as? ServerLevel)?.let(IndexedBlocks::dimensionId) ?: return null
        val radius = settings.evacuationRadius.coerceAtLeast(1.0)
        return state.selectedEvacuationZones
            .asSequence()
            .filter { it.dimension == playerDimension }
            .map { zone -> distance(player, zone) }
            .filter { it <= radius }
            .minOrNull()
    }

    private fun distance(player: ServerPlayer, zone: ExtractionZoneRef): Double = sqrt(
        player.distanceToSqr(zone.x + 0.5, zone.y + 0.5, zone.z + 0.5)
    )

    private fun expectedMatchEnd(phase: ExtractionPhase, now: Instant): Instant {
        val remaining = when (phase) {
            ExtractionPhase.ACTIVE -> settings.activeSeconds.seconds + settings.escalationSeconds.seconds + settings.evacuationSeconds.seconds
            ExtractionPhase.ESCALATION -> settings.escalationSeconds.seconds + settings.evacuationSeconds.seconds
            ExtractionPhase.EVACUATION -> settings.evacuationSeconds.seconds
        }
        return now + remaining
    }

    private fun renderPhaseBossBar(current: GameServerState.InGame, state: ExtractionMatchState, now: Instant) {
        val snapshot = phaseSnapshot(current, now) ?: return
        val second = snapshot.remainingMillis / 1000L
        val progress = snapshot.remainingMillis.toFloat() / snapshot.totalMillis.toFloat()
        if (state.phase == ExtractionPhase.EVACUATION) {
            phaseBossBars.clear(PHASE_BOSSBAR_KEY)
            val players = teams.server.playerList.players
            val safe = players.filter { isEvacuationEligible(it, state) }
            val unsafe = players - safe.toSet()
            phaseBossBars.render(
                EVAC_SAFE_BOSSBAR_KEY,
                Component.translatable("svoex.evacuation.bossbar.safe", formatDuration(snapshot.remainingMillis)),
                BossEvent.BossBarColor.GREEN,
                progress,
                safe,
            )
            phaseBossBars.render(
                EVAC_UNSAFE_BOSSBAR_KEY,
                Component.translatable("svoex.evacuation.bossbar.unsafe", formatDuration(snapshot.remainingMillis)),
                BossEvent.BossBarColor.RED,
                progress,
                unsafe,
            )
            if (second != lastBossbarSecond && second % 30L == 0L) {
                logger.info("[SVOEX][EVAC] Bossbar remaining=${formatDuration(snapshot.remainingMillis)} safe=${safe.map { it.scoreboardName }} unsafe=${unsafe.map { it.scoreboardName }}")
                lastBossbarSecond = second
            }
            return
        }

        phaseBossBars.clear(EVAC_SAFE_BOSSBAR_KEY)
        phaseBossBars.clear(EVAC_UNSAFE_BOSSBAR_KEY)
        val recipients = teams.server.playerList.players
        phaseBossBars.render(
            PHASE_BOSSBAR_KEY,
            Component.translatable(
                "svoex.phase.bossbar",
                Component.translatable(phaseNameKey(snapshot.phase)),
                formatDuration(snapshot.remainingMillis),
            ),
            bossColor(snapshot.phase),
            progress,
            recipients,
        )
        if (second != lastBossbarSecond && second % 30L == 0L) {
            logger.info("[SVOEX][PHASE] Bossbar phase=${state.phase} remaining=${formatDuration(snapshot.remainingMillis)} recipients=${recipients.size}")
            lastBossbarSecond = second
        }
    }


    private fun playPhaseTransitionEffects(phase: ExtractionPhase, selectedZones: List<ExtractionZoneRef>) {
        val players = teams.server.playerList.players
        val sound = when (phase) {
            ExtractionPhase.ACTIVE -> SoundEvents.BEACON_ACTIVATE
            ExtractionPhase.ESCALATION -> SoundEvents.NOTE_BLOCK_BELL.value()
            ExtractionPhase.EVACUATION -> SoundEvents.BEACON_POWER_SELECT
        }
        val pitch = when (phase) {
            ExtractionPhase.ACTIVE -> 1.0f
            ExtractionPhase.ESCALATION -> 0.75f
            ExtractionPhase.EVACUATION -> 1.35f
        }
        players.forEach { player ->
            player.level().playSound(null, player.blockPosition(), sound, SoundSource.PLAYERS, 0.7f, pitch)
        }
        if (phase == ExtractionPhase.EVACUATION) {
            selectedZones.forEach { zone ->
                levelForZone(zone)?.let { level ->
                    playZoneSound(level, zone, SoundEvents.BEACON_ACTIVATE, 1.4f, 1.2f)
                    sendZoneParticles(level, zone, ParticleTypes.END_ROD, 48, settings.evacuationRadius / 2.5, 1.1, settings.evacuationRadius / 2.5, 0.04)
                    sendZoneParticles(level, zone, ParticleTypes.HAPPY_VILLAGER, 18, 0.7, 0.8, 0.7, 0.03)
                }
            }
        }
        logger.info("[SVOEX][FX][PHASE] phase=$phase recipients=${players.size} selectedZones=${selectedZones.joinToString { it.key }}")
    }

    private fun tickEvacuationZoneEffects(state: ExtractionMatchState) {
        if (state.phase != ExtractionPhase.EVACUATION) return
        val gameTime = teams.server.overworld().gameTime
        if (gameTime % EVAC_ZONE_PARTICLE_INTERVAL_TICKS != 0L) return
        state.selectedEvacuationZones.forEach { zone ->
            val level = levelForZone(zone) ?: return@forEach
            sendZoneParticles(level, zone, ParticleTypes.END_ROD, 10, settings.evacuationRadius / 3.0, 0.45, settings.evacuationRadius / 3.0, 0.01)
            if (gameTime % EVAC_ZONE_SOUND_INTERVAL_TICKS == 0L) {
                playZoneSound(level, zone, SoundEvents.BEACON_AMBIENT, 0.35f, 1.35f)
            }
        }
    }

    private fun playEvacuationPresenceEffect(player: ServerPlayer, inZone: Boolean) {
        val level = player.level() as? ServerLevel ?: return
        if (inZone) {
            level.playSound(null, player.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.65f, 1.45f)
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER, player.x, player.y + 1.0, player.z, 14, 0.45, 0.75, 0.45, 0.03)
            level.sendParticles(ParticleTypes.END_ROD, player.x, player.y + 0.9, player.z, 10, 0.35, 0.55, 0.35, 0.02)
        } else {
            level.playSound(null, player.blockPosition(), SoundEvents.NOTE_BLOCK_BASS.value(), SoundSource.PLAYERS, 0.55f, 0.65f)
            level.sendParticles(ParticleTypes.SMOKE, player.x, player.y + 0.8, player.z, 10, 0.35, 0.35, 0.35, 0.02)
        }
        logger.info("[SVOEX][FX][EVAC_STATUS] player=${player.scoreboardName} uuid=${player.uuid} inZone=$inZone pos=${posSummary(player.blockPosition())}")
    }

    private fun playEvacuationResultEffect(player: ServerPlayer, success: Boolean, eliminated: Boolean) {
        val level = player.level() as? ServerLevel ?: return
        if (success) {
            level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1.0f, 1.2f)
            level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, player.x, player.y + 1.0, player.z, 36, 0.8, 0.9, 0.8, 0.12)
            level.sendParticles(ParticleTypes.END_ROD, player.x, player.y + 1.0, player.z, 24, 0.6, 0.75, 0.6, 0.06)
        } else {
            val pitch = if (eliminated) 0.55f else 0.75f
            level.playSound(null, player.blockPosition(), SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 0.9f, pitch)
            level.sendParticles(ParticleTypes.SMOKE, player.x, player.y + 0.8, player.z, 24, 0.7, 0.6, 0.7, 0.04)
        }
        logger.info("[SVOEX][FX][EVAC_RESULT] player=${player.scoreboardName} uuid=${player.uuid} success=$success eliminated=$eliminated pos=${posSummary(player.blockPosition())}")
    }

    private fun levelForZone(zone: ExtractionZoneRef): ServerLevel? {
        val location = ResourceLocation.tryParse(zone.dimension) ?: return null
        val key = ResourceKey.create(Registries.DIMENSION, location)
        return teams.server.getLevel(key)
    }

    private fun playZoneSound(level: ServerLevel, zone: ExtractionZoneRef, sound: SoundEvent, volume: Float, pitch: Float) {
        level.playSound(null, BlockPos(zone.x, zone.y, zone.z), sound, SoundSource.BLOCKS, volume, pitch)
    }

    private fun sendZoneParticles(
        level: ServerLevel,
        zone: ExtractionZoneRef,
        type: ParticleOptions,
        count: Int,
        xSpread: Double,
        ySpread: Double,
        zSpread: Double,
        speed: Double,
    ) {
        level.sendParticles(
            type,
            zone.x.toDouble() + 0.5,
            zone.y.toDouble() + 1.0,
            zone.z.toDouble() + 0.5,
            count,
            xSpread.coerceAtLeast(0.1),
            ySpread.coerceAtLeast(0.1),
            zSpread.coerceAtLeast(0.1),
            speed,
        )
    }

    private fun nextPhase(phase: ExtractionPhase): ExtractionPhase? = when (phase) {
        ExtractionPhase.ACTIVE -> ExtractionPhase.ESCALATION
        ExtractionPhase.ESCALATION -> ExtractionPhase.EVACUATION
        ExtractionPhase.EVACUATION -> null
    }

    private fun phaseDuration(phase: ExtractionPhase) = when (phase) {
        ExtractionPhase.ACTIVE -> settings.activeSeconds.seconds
        ExtractionPhase.ESCALATION -> settings.escalationSeconds.seconds
        ExtractionPhase.EVACUATION -> settings.evacuationSeconds.seconds
    }

    private fun bossColor(phase: ExtractionPhase): BossEvent.BossBarColor = when (phase) {
        ExtractionPhase.ACTIVE -> BossEvent.BossBarColor.BLUE
        ExtractionPhase.ESCALATION -> BossEvent.BossBarColor.YELLOW
        ExtractionPhase.EVACUATION -> BossEvent.BossBarColor.RED
    }

    private fun phaseNameKey(phase: ExtractionPhase): String = when (phase) {
        ExtractionPhase.ACTIVE -> "svoex.phase.active"
        ExtractionPhase.ESCALATION -> "svoex.phase.escalation"
        ExtractionPhase.EVACUATION -> "svoex.phase.evacuation"
    }

    private fun formatDuration(millis: Long): String {
        val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return "%02d:%02d".format(minutes, seconds)
    }

    private fun formatZoneList(zones: List<ExtractionZoneRef>): String = zones.joinToString { zone ->
        "${zone.dimension} ${zone.x} ${zone.y} ${zone.z}"
    }.ifBlank { "none" }

    private fun posSummary(pos: BlockPos): String = "${pos.x},${pos.y},${pos.z}"

    companion object {
        private const val PHASE_BOSSBAR_KEY = "svoex:phase"
        private const val EVAC_SAFE_BOSSBAR_KEY = "svoex:evacuation:safe"
        private const val EVAC_UNSAFE_BOSSBAR_KEY = "svoex:evacuation:unsafe"
        private const val EVAC_ZONE_PARTICLE_INTERVAL_TICKS = 10L
        private const val EVAC_ZONE_SOUND_INTERVAL_TICKS = 60L
    }
}

data class ExtractionPhaseTickResult(
    val nextState: GameServerState.InGame? = null,
    val finishMatch: Boolean = false,
)

data class ExtractionPhaseSkipResult(
    val oldPhase: ExtractionPhase,
    val newPhase: ExtractionPhase?,
    val nextState: GameServerState.InGame?,
    val finishMatch: Boolean,
)

data class ExtractionPhaseSnapshot(
    val phase: ExtractionPhase,
    val startedAt: Instant,
    val endsAt: Instant,
    val remainingMillis: Long,
    val totalMillis: Long,
    val selectedEvacuationZones: List<ExtractionZoneRef> = emptyList(),
    val evacuatedPlayers: List<UUID> = emptyList(),
)
