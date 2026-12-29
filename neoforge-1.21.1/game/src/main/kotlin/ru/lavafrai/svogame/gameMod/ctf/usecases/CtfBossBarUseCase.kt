package ru.lavafrai.svogame.gameMod.ctf.usecases

import kotlinx.datetime.Clock
import net.minecraft.network.chat.Component
import net.minecraft.world.BossEvent
import ru.lavafrai.svogame.gameMod.shared.modes.ctfRules
import ru.lavafrai.svogame.gameMod.ctf.model.GamePhase
import ru.lavafrai.svogame.gameMod.ctf.model.ctfState
import ru.lavafrai.svogame.gameMod.shared.data.GameServerState
import ru.lavafrai.svogame.gameMod.shared.platform.ServerBossBarTask
import ru.lavafrai.svogame.shared.models.game.status.OngoingGame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.milliseconds

/** CTF presentation only; phase decisions stay in [CtfPhaseUseCase]. */
class CtfBossBarUseCase(
    private val bossBars: ServerBossBarTask,
    private val notification: CtfNotificationUseCase,
    private val currentState: () -> GameServerState,
) {
    suspend fun preparation(game: OngoingGame, initial: Duration) {
        val total = initial.inWholeMilliseconds.coerceAtLeast(1)
        var notified = initial < game.ctfRules.warningSeconds.seconds
        bossBars.run(Component.translatable("bossbar.preparation.text"), BossEvent.BossBarColor.BLUE, game.ctfRules.timerUpdateMs.milliseconds) { boss ->
            val current = currentState() as? GameServerState.InGame
            if (current?.game?.gameId != game.gameId || current.ctfState?.phase != GamePhase.Preparation) return@run false
            val remaining = game.expectedPreparationsEnd - Clock.System.now()
            if (!remaining.isPositive()) return@run false
            boss.progress = (remaining.inWholeMilliseconds.toDouble() / total).coerceIn(0.0, 1.0).toFloat()
            boss.name = Component.translatable("bossbar.preparation.text_replace", format(remaining))
            if (!notified && remaining <= game.ctfRules.warningSeconds.seconds) { notification.warning(true, game.ctfRules.warningSeconds); notified = true }
            true
        }
    }

    suspend fun game(game: OngoingGame) {
        val total = minOf(game.ctfRules.timerSeconds, game.ctfRules.timeoutSeconds).seconds.inWholeMilliseconds
        var notified = false
        bossBars.run(Component.translatable("bossbar.game.text"), BossEvent.BossBarColor.YELLOW, game.ctfRules.timerUpdateMs.milliseconds) { boss ->
            val current = currentState() as? GameServerState.InGame
            if (current?.game?.gameId != game.gameId || current.ctfState?.phase != GamePhase.Game) return@run false
            val remaining = game.expectedEnd - Clock.System.now()
            if (!remaining.isPositive()) return@run false
            boss.progress = (remaining.inWholeMilliseconds.toDouble() / total).coerceIn(0.0, 1.0).toFloat()
            boss.name = Component.translatable("bossbar.game.text_replace", format(remaining))
            if (!notified && remaining <= game.ctfRules.warningSeconds.seconds) { notification.warning(false, game.ctfRules.warningSeconds); notified = true }
            true
        }
    }

    suspend fun overtime(game: OngoingGame) = bossBars.run(Component.translatable("bossbar.overtime.text"), BossEvent.BossBarColor.RED, game.ctfRules.overtimeUpdateMs.milliseconds) { boss ->
        val current = currentState() as? GameServerState.InGame
        val ctf = current?.ctfState
        if (current?.game?.gameId != game.gameId || ctf?.phase != GamePhase.Overtime) return@run false
        val remaining = ctf.flagDroppedTime?.let { game.ctfRules.flagPickupSeconds.seconds - (Clock.System.now() - it) }
        boss.progress = remaining?.let { (it.inWholeMilliseconds.toDouble() / game.ctfRules.flagPickupSeconds.seconds.inWholeMilliseconds).coerceIn(0.0, 1.0).toFloat() } ?: 1f
        boss.name = Component.translatable(if (remaining?.isPositive() == false) "bossbar.overtime.time_ended" else "bossbar.overtime.text")
        true
    }

    private fun format(duration: Duration) = "%d:%02d".format(duration.inWholeSeconds.coerceAtLeast(0) / 60, duration.inWholeSeconds.coerceAtLeast(0) % 60)
}
