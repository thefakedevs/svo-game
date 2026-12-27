package ru.lavafrai.svogame.gameMod.common.client.map

/** Physical edges only; independent of Minecraft key states, which setScreen resets. */
class MapShortcutGesture {
    enum class Action { NONE, REQUEST, CLOSE }
    private class Request(var wanted: Boolean = true, var accepted: Boolean = false)
    private val pending = ArrayDeque<Request>()
    private var current: Request? = null
    private var releaseOwner: Request? = null
    private var down = false
    private var pressedAt = 0L

    fun press(now: Long, visible: Boolean): Action {
        if (down) return Action.NONE
        down = true
        pressedAt = now
        if (visible || current != null) {
            cancel()
            return Action.CLOSE
        }
        val request = Request()
        pending.addLast(request)
        current = request
        releaseOwner = request
        return Action.REQUEST
    }

    fun release(now: Long): Action {
        if (!down) return Action.NONE
        down = false
        val owner = releaseOwner
        releaseOwner = null
        if (owner != null && owner === current && now - pressedAt >= HOLD_MILLIS) {
            cancel()
            return Action.CLOSE
        }
        return Action.NONE
    }

    /** Replies are ordered on the connection. Keep cancelled requests as tombstones. */
    fun accept(): Boolean {
        val request = pending.removeFirstOrNull() ?: return false
        if (!request.wanted || request !== current) return false
        request.accepted = true
        return true
    }

    /** A denial consumes exactly one ordered request response. */
    fun deny(): Boolean {
        val request = pending.removeFirstOrNull() ?: return false
        if (request !== current) return false
        cancel()
        return true
    }

    /** A late revoke belongs to an accepted session, never a newer pending request. */
    fun revoke(): Boolean {
        if (current?.accepted != true) return false
        cancel()
        return true
    }

    /** R9 peers have only the original ambiguous revoke response. */
    fun denyOrRevoke(): Boolean = if (current?.accepted == true) revoke() else deny()

    fun cancel() {
        current?.wanted = false
        current = null
        releaseOwner = null
    }

    fun reset(disconnected: Boolean = false): Boolean {
        val owned = current != null
        cancel()
        down = false
        if (disconnected) pending.clear()
        return owned
    }

    companion object { const val HOLD_MILLIS = 500L }
}
