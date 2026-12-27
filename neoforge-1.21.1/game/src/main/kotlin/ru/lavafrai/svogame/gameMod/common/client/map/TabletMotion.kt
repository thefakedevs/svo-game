package ru.lavafrai.svogame.gameMod.common.client.map

/** Linear travel time, independent of game ticks. The pose curves are sampled in either direction. */
internal class TabletMotion {
    private var start = 0L
    private var from = 0f
    private var raising = false

    fun turn(open: Boolean, now: Long) {
        from = position(now)
        start = now
        raising = open
    }

    fun position(now: Long): Float {
        val elapsed = (now - start).coerceAtLeast(0L)
        return if (raising) (from + elapsed / 400f).coerceAtMost(1f)
        else (from - elapsed / 280f).coerceAtLeast(0f)
    }

    fun stop() {
        raising = false
        from = 0f
    }

    /** Units are screen heights. Raise first, then bring the glass square to the eye. */
    class Pose(progress: Float) {
        private val low = 1f - ease((progress - 0.035f) / 0.50f)
        private val reach = 1f - ease((progress - 0.47f) / 0.53f)
        private val tilt = 1f - ease(progress / 0.94f)
        val x = 0.19f * low - 0.038f * reach
        val y = -1.61f * low - 0.034f * reach
        val distance = EYE + 0.65f * reach + 0.19f * low
        val pitch = -38f * tilt - 8f * low
        val yaw = -16f * tilt + 3f * reach
        val roll = 14f * tilt - 2.5f * reach
        val grip = low
    }

    companion object {
        const val EYE = 0.90f
        fun holster(progress: Float) = ease(progress / 0.19f)

        private fun ease(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            return x * x * (3f - 2f * x)
        }
    }
}
