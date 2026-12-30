package ru.lavafrai.svogame.gameMod.trigger

import kotlinx.serialization.Serializable
import ru.lavafrai.svogame.shared.models.TriggerMap
import ru.lavafrai.svogame.shared.models.match.MatchResult
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.random.Random

const val SECOND = 20
const val BATTLE_TIMER_SECONDS = 15 * 60

@Serializable
data class TriggerRules(
    val preparationSeconds: Int = 300,
    val timeoutSeconds: Int = 7200,
    val scoreLimit: Int = 600,
    val pointSeconds: Int = 2,
    val payoutSeconds: Int = 20,
    val timerSeconds: Int = BATTLE_TIMER_SECONDS,
    val warningSeconds: Int = 300,
    val hudIntervalTicks: Int = 5,
    val checkpointTicks: Int = 600,
) {
    fun validate() {
        require(checkpointTicks in 1..86400)
        require(timerSeconds in 1..86400 && warningSeconds in 0..86400 && hudIntervalTicks in 1..1200)
        require(preparationSeconds in 0..86400) { "Invalid trigger.preparationSeconds" }
        require(timeoutSeconds in 1..86400) { "Invalid trigger.timeoutSeconds" }
        require(scoreLimit in 1..1_000_000) { "Invalid trigger.scoreLimit" }
        require(pointSeconds in 1..timeoutSeconds) { "Invalid trigger.pointSeconds" }
        require(payoutSeconds in 1..86400) { "Invalid trigger.payoutSeconds" }
    }
}

/** All mutable state belongs to one server thread. No real-time clocks or client input. */
@Serializable
data class TriggerRound(
    val rules: TriggerRules,
    val scores: MutableMap<String, Int>,
    val position: TriggerPosition,
    var preparationLeft: Int = rules.preparationSeconds * SECOND,
    var ticks: Int = 0,
    val presence: MutableMap<String, TriggerPresence> = mutableMapOf(),
) {
    val preparing: Boolean get() = preparationLeft > 0
    val timerVisible: Boolean get() = preparing || remaining <= rules.timerSeconds * SECOND
    val phase: String get() = if (preparing) "Preparation" else "Game"
    val remaining: Int get() = if (preparing) preparationLeft else rules.timeoutSeconds * SECOND - ticks

    /** Call once after moving and sampling. Only the current snapshot can win this point. */
    fun scoreTick(counts: Map<String, Int>): MatchResult? {
        check(!preparing)
        ticks++
        if (ticks % (rules.pointSeconds * SECOND) == 0) {
            val leader = uniqueLeader(counts)
            if (leader != null) {
                val score = scores.getValue(leader) + 1
                scores[leader] = score
                if (score >= rules.scoreLimit) return result("limit", leader)
            }
        }
        return if (remaining <= 0) result("timeout", uniqueLeader(scores)) else null
    }

    fun result(reason: String, winner: String? = null) = MatchResult(winner, scores.toMap(), reason)

    private fun uniqueLeader(values: Map<String, Int>): String? {
        val max = values.values.maxOrNull() ?: return null
        if (max == 0) return null
        return values.entries.singleOrNull { it.value == max }?.key
    }
}

/** Public timing only. Destinations stay in the server checkpoint. */
data class TriggerShift(val moving: Boolean, val seconds: Int) {
    init { require(seconds > 0) }
    val warning get() = !moving && seconds <= 30
}

@Serializable
data class TriggerPosition(
    var x: Double,
    var z: Double,
    private var targetX: Double = x,
    private var targetZ: Double = z,
    var waitTicks: Int = 0,
    private var travelTicksLeft: Int = 0,
) {
    companion object {
        fun atStart(map: TriggerMap) =
            TriggerPosition(map.centerX, map.centerZ, waitTicks = map.pauseSeconds * SECOND)
    }

    fun shift(map: TriggerMap): TriggerShift? {
        // A continuously moving square has no stop to count down to.
        if (map.pauseSeconds == 0) return null
        if (waitTicks > 0) return TriggerShift(false, (waitTicks + SECOND - 1) / SECOND)
        if (map.travelSeconds > 0) {
            // After the last stationary tick the destination is picked on the next tick.
            val left = if (travelTicksLeft > 0) travelTicksLeft else map.travelSeconds * SECOND
            return TriggerShift(true, (left + SECOND - 1) / SECOND)
        }
        // Legacy maps use blocks per second. There is no ETA until a target has been chosen.
        val distance = hypot(targetX - x, targetZ - z)
        if (distance == 0.0) return TriggerShift(false, 1)
        return TriggerShift(true, ceil(distance / map.speed).toInt().coerceAtLeast(1))
    }

    fun move(map: TriggerMap, random: Random = Random.Default) {
        if (waitTicks > 0) {
            waitTicks--
            return
        }
        if (travelTicksLeft == 0 && x == targetX && z == targetZ) {
            val span = map.areaSize - map.triggerSize
            targetX = map.centerX + (random.nextDouble() - 0.5) * span
            targetZ = map.centerZ + (random.nextDouble() - 0.5) * span
        }
        // Store the remaining ticks in the checkpoint. Each leg is linear, regardless of its length.
        // Old checkpoints may already contain an unfinished destination without a timer.
        if (map.travelSeconds > 0) {
            if (travelTicksLeft == 0) travelTicksLeft = map.travelSeconds * SECOND
            if (travelTicksLeft == 1) {
                arrive(map)
            } else {
                x += (targetX - x) / travelTicksLeft
                z += (targetZ - z) / travelTicksLeft
                travelTicksLeft--
            }
            return
        }
        val distance = hypot(targetX - x, targetZ - z)
        val step = map.speed / SECOND
        if (distance <= step) {
            arrive(map)
        } else {
            x += (targetX - x) * (step / distance)
            z += (targetZ - z) * (step / distance)
        }
    }

    private fun arrive(map: TriggerMap) {
        x = targetX
        z = targetZ
        travelTicksLeft = 0
        waitTicks = map.pauseSeconds * SECOND
    }

    fun contains(map: TriggerMap, px: Double, pz: Double): Boolean =
        abs(px - x) <= map.triggerSize / 2 && abs(pz - z) <= map.triggerSize / 2
}

fun TriggerMap.insideArea(x: Double, z: Double): Boolean =
    abs(x - centerX) <= areaSize / 2 && abs(z - centerZ) <= areaSize / 2

@Serializable
data class SidePresence(var triggerTicks: Int = 0, var outerTicks: Int = 0)

enum class TriggerZone { OUTSIDE, HOT, TRIGGER }

/** Statistics survive interruptions. A payable interval must be continuous, even at tick granularity. */
@Serializable
class TriggerPresence {
    val bySide = mutableMapOf<String, SidePresence>()
    // The HUD reflects this tick, not the current payout tier or the last saved location.
    @kotlinx.serialization.Transient
    var zone: TriggerZone = TriggerZone.OUTSIDE
        private set
    private var intervalTicks = 0
    private var fullTrigger = true

    // Null means no payout, true is the higher rate, false is the lower rate.
    fun inside(side: String, trigger: Boolean, period: Int): Boolean? {
        zone = if (trigger) TriggerZone.TRIGGER else TriggerZone.HOT
        val stats = bySide.getOrPut(side) { SidePresence() }
        if (trigger) stats.triggerTicks++ else stats.outerTicks++
        fullTrigger = fullTrigger && trigger
        if (++intervalTicks < period) return null
        val earned = fullTrigger
        resetInterval()
        return earned
    }

    fun interrupt() {
        zone = TriggerZone.OUTSIDE
        resetInterval()
    }

    private fun resetInterval() {
        intervalTicks = 0
        fullTrigger = true
    }
}
