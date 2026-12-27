package dev.svocraft.test

import ru.lavafrai.svogame.gameMod.common.client.map.MapShortcutGesture
import ru.lavafrai.svogame.gameMod.common.client.map.MapShortcutGesture.Action.*

fun main() {
    var cases = 0
    fun scenario(name: String, run: (MapShortcutGesture) -> Unit) {
        try { run(MapShortcutGesture()); cases++ }
        catch (failure: Throwable) { throw AssertionError(name, failure) }
    }
    for (duration in listOf(0L, 1L, 499L, 500L, 501L, 2000L)) {
        for (replyFirst in listOf(false, true)) scenario("duration=$duration replyFirst=$replyFirst") { g ->
            check(g.press(100, false) == REQUEST)
            if (replyFirst) check(g.accept())
            check(g.release(100 + duration) == if (duration >= 500) CLOSE else NONE)
            if (!replyFirst) check(g.accept() == (duration < 500))
            if (duration < 500) check(g.press(3000, true) == CLOSE)
            else check(g.press(3000, false) == REQUEST)
        }
    }
    scenario("repeat does not restart timer or request") { g ->
        check(g.press(10, false) == REQUEST)
        repeat(30) { check(g.press(20L + it, false) == NONE) }
        check(g.accept())
        check(g.release(510) == CLOSE)
        check(g.release(511) == NONE)
    }
    scenario("close before response, then open; stale open must not win") { g ->
        check(g.press(0, false) == REQUEST); g.release(10)
        check(g.press(20, false) == CLOSE); g.release(30)
        check(g.press(40, false) == REQUEST); g.release(50)
        check(!g.accept()); check(g.accept())
    }
    scenario("refused old request cannot cancel newer one") { g ->
        g.press(0, false); g.release(10); g.press(20, false); g.release(30)
        check(g.press(40, false) == REQUEST)
        check(!g.deny()); check(g.accept())
        check(g.release(540) == CLOSE)
    }
    scenario("denial then fresh press") { g ->
        check(g.press(0, false) == REQUEST); check(g.deny()); g.release(600)
        check(g.press(700, false) == REQUEST); check(g.accept())
    }
    scenario("command or item supersedes pending shortcut") { g ->
        g.press(0, false); g.cancel()
        check(g.release(700) == NONE); check(!g.accept()); check(!g.deny())
        check(g.press(800, true) == CLOSE)
    }
    scenario("command or item survives shortcut denial") { g ->
        g.press(0, false); g.cancel()
        check(!g.deny()); check(g.release(700) == NONE)
    }
    scenario("revocation while held") { g ->
        g.press(0, false); check(g.accept()); check(g.revoke())
        check(g.release(1000) == NONE); check(!g.accept())
    }
    for (reason in listOf("focus", "other GUI", "death", "binding", "world transfer")) scenario(reason) { g ->
        g.press(0, false); check(g.reset()); check(!g.accept())
        check(g.release(1000) == NONE); check(g.press(1100, false) == REQUEST)
        check(g.accept())
    }
    scenario("disconnect discards requests from old connection") { g ->
        g.press(0, false); g.reset(disconnected = true)
        check(g.press(1000, false) == REQUEST); check(g.accept()); check(!g.accept())
    }
    scenario("release from a close press cannot close subsequent manual map") { g ->
        g.press(0, true); g.cancel(); check(g.release(1000) == NONE)
    }
    scenario("unsolicited replies are ignored") { g -> check(!g.accept()); check(!g.deny()) }
    scenario("late revoke after a new press does not consume its reply") { g ->
        g.press(0, false); check(g.accept()); g.release(10)
        g.press(20, true); g.release(30)
        check(g.press(40, false) == REQUEST)
        check(!g.revoke()); check(g.accept()); check(g.release(540) == CLOSE)
    }
    scenario("Velocity reentry drops an unanswered request from the previous world") { g ->
        repeat(5) { world ->
            check(g.press(world * 1000L, false) == REQUEST)
            check(g.reset(disconnected = true)) // Same client connection, new backend/world epoch.
        }
        check(g.press(6000, false) == REQUEST); check(g.accept())
        check(g.release(6499) == NONE)
    }
    scenario("Velocity clears cancelled tombstones even when no response will arrive") { g ->
        g.press(0, false); g.release(500); g.reset(disconnected = true)
        check(g.press(1000, false) == REQUEST); check(g.accept())
    }
    scenario("focus reset has no ownership of item or command maps") { g ->
        g.press(0, false); g.cancel()
        check(!g.reset()); check(!g.deny()); check(!g.revoke())
    }
    scenario("R9 revocation fallback") { g ->
        g.press(0, false); check(g.denyOrRevoke()); g.release(10)
        g.press(300, false); check(g.accept()); check(g.denyOrRevoke())
    }
    scenario("unsolicited denial cannot close an accepted map") { g ->
        g.press(0, false); check(g.accept()); check(!g.deny())
        check(g.release(500) == CLOSE)
    }
    println("PASS map shortcut: $cases boundary and lifecycle scenarios")
}
