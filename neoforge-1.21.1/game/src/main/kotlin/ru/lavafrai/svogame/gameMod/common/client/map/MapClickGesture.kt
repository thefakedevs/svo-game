package ru.lavafrai.svogame.gameMod.common.client.map

import kotlin.math.hypot

/** Resolve two completed map clicks before consuming the OP's single-click action. */
internal class MapClickGesture {
    enum class Action { NONE, REMOVE_MARKER, TELEPORT }
    private data class Click(val x: Double, val y: Double, val time: Long)
    private var first: Click? = null

    fun click(x: Double, y: Double, now: Long, canTeleport: Boolean): Action {
        val previous = first
        first = null
        if (!canTeleport) return Action.REMOVE_MARKER
        if (previous != null && now - previous.time in 0..INTERVAL_MS &&
            hypot(x - previous.x, y - previous.y) <= RADIUS) return Action.TELEPORT
        first = Click(x, y, now)
        return if (previous == null) Action.NONE else Action.REMOVE_MARKER
    }

    /** Flush on ordinary close as well, so clicking once and closing immediately still removes a pin. */
    fun single(now: Long, closing: Boolean = false): Boolean {
        val pending = first ?: return false
        if (!closing && now - pending.time <= INTERVAL_MS) return false
        first = null
        return true
    }

    fun cancel() { first = null }

    private companion object {
        const val INTERVAL_MS = 275L
        const val RADIUS = 4.0
    }
}
