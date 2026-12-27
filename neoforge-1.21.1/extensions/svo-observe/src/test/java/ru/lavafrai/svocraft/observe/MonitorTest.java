package ru.lavafrai.svocraft.observe;

import java.util.Arrays;
import java.util.Locale;
import static ru.lavafrai.svocraft.observe.TickWindow.*;
import static ru.lavafrai.svocraft.observe.Disconnects.Kind;

/** Deterministic clock, no Minecraft world, network, player data or sleeps. */
public final class MonitorTest {
    public static void main(String[] args) {
        Locale.setDefault(Locale.forLanguageTag("ru-RU"));
        distribution();
        idleAndFrozen();
        alarms();
        disconnects();
        sustained();
    }

    private static void must(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }

    private static void none(PerformanceMonitor.Notice line) {
        if (line != null) throw new AssertionError("Unexpected " + line.message());
    }

    private static void expect(PerformanceMonitor.Notice line, boolean warn, String... words) {
        must(line != null && line.warning() == warn, "Wrong log level " + line);
        var fields = Arrays.asList(line.message().split(" "));
        for (String word : words) must(fields.contains(word), "Missing " + word + " in " + line.message());
    }

    private static void distribution() {
        var monitor = new PerformanceMonitor(0);
        monitor.joined(0, 20);
        int[] pings = new int[24];
        for (int i = 0; i < 20; i++) pings[i] = 20 - i;
        pings[20] = Integer.MAX_VALUE;
        monitor.vitals(pings, 20);
        for (int i = 1; i <= 100; i++) none(monitor.completed(i * 100 * MILLIS, i * MILLIS, 20, false, 20));
        expect(monitor.snapshot(10 * SECOND), false, "state=active", "span_s=10", "ticks=100", "tps=10.00",
            "tps_min=10.00", "tps_p95=10.00", "tps_max=10.00", "mspt_p95=95.00", "mspt_max=100.00",
            "ping_avg_ms=10", "ping_p95_ms=19", "ping_max_ms=20");
        none(monitor.periodic(300 * SECOND - 1));
        expect(monitor.periodic(300 * SECOND), false, "reason=periodic", "ticks=100");
        none(monitor.periodic(301 * SECOND));
        expect(monitor.snapshot(301 * SECOND), false, "span_s=1", "ticks=0", "tps=na", "mspt_p95=na");
        var window = new TickWindow(0);
        for (int i = 100; i >= 1; i--) window.sampleHeap(i * MIB);
        must(window.summary(SECOND, 20).contains("heap_p95_mib=95 heap_peak_mib=100"), "heap percentiles");
        System.out.println("PASS periodic snapshots, reset, MSPT/TPS/heap and ping percentiles");
    }

    private static void idleAndFrozen() {
        long start = Long.MAX_VALUE - SECOND;
        var m = new PerformanceMonitor(start);
        for (int i = 0; i <= 20; i++) none(m.completed(start + i * 50 * MILLIS, MILLIS, 0, false, 20));
        expect(m.snapshot(start + SECOND), false, "ticks=20", "tps=20.00", "state=idle", "ping_avg_ms=na");
        long now = start + 3_600 * SECOND;
        none(m.poll(now));
        none(m.completed(now, 30 * SECOND, 0, false, 20));
        m.joined(now, 1);
        none(m.completed(now += 50 * MILLIS, 30 * SECOND, 1, false, 20));
        expect(m.snapshot(now), false, "ticks=21", "tps=20.00", "mspt_max=50.00", "slow_ticks=0");
        none(m.completed(now += 50 * MILLIS, MILLIS, 1, true, 20));
        none(m.poll(now + 90 * SECOND));
        expect(m.snapshot(now), false, "state=paused");
        none(m.completed(now += 90 * SECOND, 30 * SECOND, 1, false, 20));
        none(m.departed(now, 1, Kind.PEER));
        none(m.poll(now += 1_800 * SECOND));
        expect(m.periodic(now), false, "state=idle", "ping_max_ms=na", "ticks=21");
        System.out.println("PASS empty lobby, wake, frozen ticks, last logout and clock rollover");
    }

    private static void alarms() {
        var m = new PerformanceMonitor(0);
        m.joined(0, 4);
        none(m.completed(249 * MILLIS, 249 * MILLIS, 4, false, 20));
        expect(m.completed(499 * MILLIS, 250 * MILLIS, 4, false, 20), true, "event=slow_tick", "tick_ms=250");
        none(m.completed(SECOND, 500 * MILLIS, 4, false, 20));
        none(m.poll(6 * SECOND - 1));
        expect(m.poll(6 * SECOND), true, "event=stall", "gap_ms=5000");
        none(m.poll(66 * SECOND - 1));
        expect(m.poll(66 * SECOND), true, "event=stall", "gap_ms=65000");
        expect(m.completed(67 * SECOND, 66 * SECOND, 4, false, 20), false,
            "event=recovered", "source=tick", "gap_ms=66000", "mspt_max=66000.00", "slow_ticks=3");
        none(m.poll(67 * SECOND));
        expect(m.completed(68 * SECOND, SECOND, 4, false, 20), true, "event=slow_tick");
        var gc = new PerformanceMonitor(0);
        gc.joined(0, 1);
        expect(gc.completed(6 * SECOND, 2 * MILLIS, 1, false, 20), true,
            "event=recovered", "detected=after_gap", "gap_ms=6000");
        none(gc.completed(12 * SECOND, 6 * SECOND, 1, false, 20));
        expect(gc.close(12 * SECOND), false, "reason=stop");
        none(gc.close(12 * SECOND));
        none(gc.poll(200 * SECOND));
        none(gc.periodic(1_000 * SECOND));
        System.out.println("PASS long ticks, independent stall watch, cooldown, recovery and shutdown");
    }

    private static void disconnects() {
        must(Disconnects.classify("disconnect.timeout") == Kind.NETWORK, "timeout");
        must(Disconnects.classify("disconnect.genericReason") == Kind.NETWORK, "connection exception");
        must(Disconnects.classify("disconnect.endOfStream") == Kind.PEER, "ambiguous transport close");
        must(Disconnects.classify("multiplayer.disconnect.kicked") == Kind.OTHER, "kick");
        var m = new PerformanceMonitor(0);
        m.joined(0, 10);
        for (int n = 0; n < 20; n++) none(m.departed(0, 10, Kind.NETWORK));
        for (int n = 10; n > 0; n--) none(m.departed(SECOND, n, Kind.OTHER));
        m.joined(20 * SECOND, 10);
        none(m.departed(20 * SECOND, 10, Kind.PEER));
        none(m.departed(21 * SECOND, 9, Kind.PEER));
        expect(m.departed(22 * SECOND, 8, Kind.PEER), false, "event=peer_burst", "lost=3", "peak=10");
        expect(m.departed(23 * SECOND, 7, Kind.NETWORK), true, "event=disconnect_burst", "transport_errors=1");
        none(m.departed(24 * SECOND, 6, Kind.NETWORK));
        for (long t = 24; t <= 53; t++) none(m.completed(t * SECOND, MILLIS, 5, false, 20));
        none(m.poll(53 * SECOND));
        none(m.completed(54 * SECOND, MILLIS, 5, true, 20));
        none(m.completed(54 * SECOND, MILLIS, 5, false, 20));
        expect(m.poll(54 * SECOND), false, "event=recovered", "source=network", "quiet_s=30");
        none(m.poll(54 * SECOND));
        var big = new PerformanceMonitor(0);
        big.joined(0, 40);
        for (int i = 0; i < 7; i++) none(big.departed(i * SECOND, 40 - i, Kind.NETWORK));
        expect(big.departed(7 * SECOND, 33, Kind.NETWORK), true, "lost=8", "transport_errors=8");
        var spread = new PerformanceMonitor(0);
        none(spread.departed(0, 10, Kind.NETWORK));
        none(spread.departed(5 * SECOND, 9, Kind.NETWORK));
        none(spread.departed(10 * SECOND + 1, 8, Kind.NETWORK));
        System.out.println("PASS connection loss bursts, proxy ambiguity, reconnect churn and recovery");
    }

    private static void sustained() {
        var m = new PerformanceMonitor(0);
        m.joined(0, 40);
        int[] pings = new int[40];
        int total = 1_200_000;
        int reports = 0;
        long start = System.nanoTime();
        for (int i = 1; i <= total; i++) {
            long now = i * 50L * MILLIS;
            none(m.completed(now, (4 + i % 11) * MILLIS, 40, false, 20));
            if (i % 20 == 0) {
                m.vitals(pings, pings.length);
                none(m.poll(now));
                var report = m.periodic(now);
                if (report != null) {
                    expect(report, false, "ticks=6000", "tps=20.00", "mspt_p95=14.00", "mspt_max=14.00");
                    reports++;
                }
            }
        }
        must(reports == 200, "interval drift");
        System.out.println("PASS " + total + " simulated ticks, " + reports + " intervals, "
            + (System.nanoTime() - start) / MILLIS + " ms elapsed");
    }
}
