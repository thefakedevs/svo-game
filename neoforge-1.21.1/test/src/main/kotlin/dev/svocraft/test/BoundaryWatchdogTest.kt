package dev.svocraft.test

import net.minecraft.Util
import net.minecraft.client.Minecraft
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.GameType
import net.minecraft.world.level.Level
import ru.lavafrai.svogame.gameMod.ctf.client.CtfBoundaryHud
import ru.lavafrai.svogame.gameMod.ctf.network.CtfBoundaryStatePacket

/** Run before the real CTF rounds. Deliberately omit the inactive packet. */
object BoundaryWatchdogTest {
    private enum class Phase { START, FIRST, REFRESHED, TO_NETHER, NETHER, TO_WORLD, WORLD, DONE }
    @Volatile private var phase = Phase.START
    private var ready = 0
    private var ticks = 0
    private var first = 0L
    private var refreshed = 0L
    private var survivedFirstDeadline = false
    private var transfer = 0L

    private fun warning(forbidden: Boolean): Long {
        CtfBoundaryHud.update(CtfBoundaryStatePacket(true, 10_000, 10_000, 0, forbidden))
        check(BoundaryHudTest.active())
        return Util.getMillis()
    }

    fun client(mc: Minecraft): Boolean {
        if (phase == Phase.DONE) return true
        check(++ticks <= 800) { "Watchdog hung in $phase" }
        val now = Util.getMillis()
        when (phase) {
            Phase.START -> if (mc.screen == null && mc.overlay == null && ++ready >= 25) {
                mc.options.hideGui = true
                first = warning(false)
                phase = Phase.FIRST
            }
            Phase.FIRST -> if (now - first >= 1100L) {
                check(BoundaryHudTest.active())
                refreshed = warning(true)
                phase = Phase.REFRESHED
            }
            Phase.REFRESHED -> {
                val since = now - refreshed
                if (since < 1950) {
                    check(BoundaryHudTest.active()) { "Watchdog fired early at $since" }
                    if (now - first > 2100) survivedFirstDeadline = true
                }
                check(since < 3000L) { "No reset without a final packet while GUI hidden" }
                if (BoundaryHudTest.cleared()) {
                    check(survivedFirstDeadline && since >= 1950)
                    println("SUITE PASS bounds-watchdog renewed, then stale after $since ms with GUI hidden")
                    mc.options.hideGui = false
                    transfer = warning(false)
                    phase = Phase.TO_NETHER
                }
            }
            Phase.NETHER -> if (mc.level?.dimension() == Level.NETHER) {
                check(BoundaryHudTest.cleared()) { "Warning followed player into another dimension" }
                check(now - transfer < 2000L) { "Transfer took too long to distinguish from timeout" }
                println("SUITE PASS bounds-transfer world replacement after ${now - transfer} ms")
                phase = Phase.TO_WORLD
            }
            Phase.WORLD -> if (mc.level?.dimension() == Level.OVERWORLD && mc.screen == null) {
                check(BoundaryHudTest.cleared())
                phase = Phase.DONE
            }
            else -> Unit
        }
        return false
    }

    private var prepared = false
    fun server(p: ServerPlayer): Boolean {
        when (phase) {
            Phase.FIRST -> if (!prepared) {
                prepared = true
                checkNotNull(p.server.getLevel(Level.NETHER)).getChunk(0, 0)
            }
            Phase.TO_NETHER -> {
                p.setGameMode(GameType.CREATIVE)
                p.teleportTo(checkNotNull(p.server.getLevel(Level.NETHER)), 0.5, 130.0, 0.5, 0f, 0f)
                phase = Phase.NETHER
            }
            Phase.TO_WORLD -> {
                p.teleportTo(p.server.overworld(), 0.5, -60.0, 0.5, 0f, 0f)
                p.setGameMode(GameType.SURVIVAL)
                phase = Phase.WORLD
            }
            Phase.DONE -> return true
            else -> Unit
        }
        return false
    }
}
