package ru.lavafrai.svocraft.observe;

import java.util.Arrays;
import static ru.lavafrai.svocraft.observe.TickWindow.*;

/**
 * All mutable data is local to one server lifecycle. The watcher sees aggregates only.
 * The server and watcher take the same short lock, but neither logs while holding it.
 */
final class PerformanceMonitor {
    static final long REPORT = 300 * SECOND;
    static final long STALL = 5 * SECOND;
    static final long SLOW = 250 * MILLIS;
    static final long QUIET = 30 * SECOND;
    static final long COOLDOWN = 60 * SECOND;

    record Notice(boolean warning, String message) {}
    private static final class Limit {
        private boolean sent;
        private long at;
        boolean allow(long now) {
            if (sent && now - at < COOLDOWN) return false;
            sent = true;
            at = now;
            return true;
        }
    }

    private final TickWindow window;
    private final Disconnects disconnects = new Disconnects();
    private final Limit slow = new Limit(), stall = new Limit(), peers = new Limit(), transport = new Limit();
    private int online, pingCount, pingMean, pingP95, pingMax;
    private long heartbeat, lastNetworkError;
    private float targetRate = 20;
    private boolean initialized, running, paused, warnedStall, warnedNetwork, closed;

    PerformanceMonitor(long now) {
        window = new TickWindow(now);
        heartbeat = now;
    }

    synchronized void joined(long now, int players) {
        if (closed) return;
        online = players;
        if (!running && !paused && players > 0) {
            running = true;
            initialized = true;
            heartbeat = now;
        }
    }

    /** The caller passes a reusable buffer of non-negative ping values on the server thread. */
    synchronized void vitals(int[] pings, int length) {
        pingCount = length;
        if (length != 0) {
            Arrays.sort(pings, 0, length);
            long total = 0;
            for (int i = 0; i < length; i++) total += pings[i];
            pingMean = (int) (total / length);
            pingP95 = pings[(length * 95 - 1) / 100];
            pingMax = pings[length - 1];
        }
        window.sampleHeap(usedHeap());
    }

    synchronized Notice completed(long now, long duration, int players, boolean suspended, float rate) {
        if (closed) return null;
        online = players;
        boolean wasPaused = paused;
        paused = suspended;
        targetRate = rate;
        boolean wasRunning = running;
        long gap = now - heartbeat;
        // A join can wake a paused lobby during a tick. Its earlier sleep is not active tick work.
        duration = Math.min(duration, gap);
        running = players > 0 && !suspended;
        heartbeat = now;
        // Report ordinary idle tick performance, skip deliberate pauses and the first tick after sleep.
        if (initialized && !wasPaused && !paused && gap > 0 && wasRunning == running && (running || gap <= SECOND)) {
            window.add(duration, gap, rate);
            if (duration >= SLOW) window.slowTicks++;
        }
        initialized = true;
        if (warnedStall) {
            warnedStall = false;
            return notice(false, "recovered", " source=tick gap_ms=" + gap / MILLIS, now, true);
        }
        if (!wasRunning || !running) return null;
        // A stop-the-world pause can freeze the watchdog as well as the tick thread.
        if (gap >= STALL) {
            if (stall.allow(now)) return notice(true, "recovered",
                " source=tick detected=after_gap gap_ms=" + gap / MILLIS, now, true);
        } else if (duration >= SLOW && slow.allow(now)) {
            return notice(true, "slow_tick", " tick_ms=" + duration / MILLIS, now, false);
        }
        return null;
    }

    synchronized Notice departed(long now, int onlineBefore, Disconnects.Kind kind) {
        if (closed) return null;
        online = Math.max(0, onlineBefore - 1);
        if (online == 0) running = false;
        window.departures++;
        if (kind == Disconnects.Kind.NETWORK) {
            window.errors++;
            lastNetworkError = now;
        }
        var burst = disconnects.add(now, onlineBefore, kind);
        if (burst == null) return null;
        boolean confirmed = burst.transportErrors() > 0;
        if (!(confirmed ? transport : peers).allow(now)) return null;
        if (confirmed) warnedNetwork = true;
        return notice(confirmed, confirmed ? "disconnect_burst" : "peer_burst",
            " window_s=10 lost=" + burst.lost() + " peak=" + burst.peak()
                + " transport_errors=" + burst.transportErrors(), now, false);
    }

    /** Called once per second by a daemon. This must not touch the server or the player list. */
    synchronized Notice poll(long now) {
        if (closed) return null;
        if (running && now - heartbeat >= STALL && stall.allow(now)) {
            warnedStall = true;
            return notice(true, "stall", " gap_ms=" + (now - heartbeat) / MILLIS, now, false);
        }
        if (warnedNetwork && running && now - heartbeat < STALL && now - lastNetworkError >= QUIET) {
            warnedNetwork = false;
            return notice(false, "recovered", " source=network quiet_s=" + QUIET / SECOND, now, true);
        }
        return null;
    }

    synchronized Notice periodic(long now) {
        if (closed || window.age(now) < REPORT) return null;
        Notice line = notice(false, "summary", " reason=periodic", now, true);
        window.reset(now);
        return line;
    }

    synchronized Notice snapshot(long now) {
        return notice(false, "summary", " reason=console", now, true);
    }

    synchronized Notice close(long now) {
        if (closed) return null;
        closed = true;
        return notice(false, "summary", " reason=stop", now, true);
    }

    private static long usedHeap() {
        var vm = Runtime.getRuntime();
        return vm.totalMemory() - vm.freeMemory();
    }

    private Notice notice(boolean warn, String event, String details, long now, boolean summary) {
        String state = paused ? "paused" : online == 0 ? "idle" : "active";
        String ping = pingCount == 0 || online == 0 || pingCount != online
            ? " ping_avg_ms=na ping_p95_ms=na ping_max_ms=na"
            : " ping_avg_ms=" + pingMean + " ping_p95_ms=" + pingP95 + " ping_max_ms=" + pingMax;
        return new Notice(warn, "SVO_OBSERVE event=" + event + details + " state=" + state + " online=" + online
            + (summary ? window.summary(now, targetRate) : "") + " heap_mib=" + usedHeap() / MIB
            + " heap_max_mib=" + Runtime.getRuntime().maxMemory() / MIB + ping);
    }
}
