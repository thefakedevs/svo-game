package dev.svocraft.test

import ru.lavafrai.svogame.metrics.damage.DeathReports
import java.util.UUID

fun main() {
    val reports = DeathReports()
    val first = UUID.randomUUID()
    val second = UUID.randomUUID()
    val published = mutableListOf<Pair<UUID, String>>()
    fun death(victim: UUID, source: String, canceled: Boolean = false) {
        if (reports.report(victim, canceled)) published += victim to source
    }

    // PlayerRevive cancels the downing; the subsequent actual death is still eligible.
    death(first, "superbwarfare:vehicle_strike", canceled = true)
    check(published.isEmpty())
    death(first, "superbwarfare:vehicle_strike")
    check(!reports.observeAlive(first, false))
    death(first, "superbwarfare:custom_explosion")
    check(published == listOf(first to "superbwarfare:vehicle_strike"))

    // Two casualties from the same collision are two distinct frags.
    death(second, "superbwarfare:vehicle_strike")
    death(second, "superbwarfare:custom_explosion")
    check(published.size == 2 && published.last().first == second)

    // A respawn permits the same victim to die again, but does not touch other lives.
    reports.newLife(first)
    death(first, "superbwarfare:vehicle_strike")
    death(first, "superbwarfare:custom_explosion")
    death(second, "superbwarfare:custom_explosion")
    check(published.size == 3 && published.last().first == first)

    // Restoration of the same living entity, with no respawn event, is also a new life.
    check(reports.observeAlive(second, true))
    check(!reports.observeAlive(second, true))
    death(second, "superbwarfare:vehicle_strike", canceled = true)
    death(second, "superbwarfare:custom_explosion")
    death(second, "superbwarfare:vehicle_strike")
    check(published.size == 4 && published.last() == (second to "superbwarfare:custom_explosion"))

    reports.reset()
    check(reports.report(first, false) && reports.report(second, false))
    println("PASS canceled death, vehicle strike plus explosion, distinct victims and restored lives")
}
