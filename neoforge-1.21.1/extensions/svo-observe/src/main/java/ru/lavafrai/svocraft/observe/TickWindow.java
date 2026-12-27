package ru.lavafrai.svocraft.observe;

import java.util.Arrays;
import java.util.Locale;

/**
 * Wall-clock reporting interval. At normal 20 TPS the ring holds all five minutes.
 * Tick sprints are deliberately excluded by the adapter.
 */
final class TickWindow {
    static final long SECOND = 1_000_000_000L;
    static final long MILLIS = 1_000_000L;
    static final long MIB = 1024 * 1024L;

    private final Samples ticks = new Samples(6_144);
    private final Samples tps = new Samples(320);
    private final Samples heap = new Samples(320);
    private long started, elapsed, sliceNanos;
    private int sliceTicks;
    int slowTicks, departures, errors;

    TickWindow(long now) {
        started = now;
    }

    long age(long now) {
        return Math.max(0, now - started);
    }

    void add(long duration, long interval, float target) {
        ticks.add(duration);
        elapsed += interval;
        sliceNanos += interval;
        sliceTicks++;
        if (sliceNanos >= SECOND) {
            tps.add(Math.round(rate(sliceTicks, sliceNanos, target) * 1_000));
            sliceNanos = 0;
            sliceTicks = 0;
        }
    }

    void sampleHeap(long usedBytes) {
        heap.add(usedBytes / MIB);
    }

    private static double rate(int count, long elapsed, float target) {
        return elapsed <= 0 ? 0 : Math.min(target, count * (double) SECOND / elapsed);
    }

    String summary(long now, float target) {
        // Missing samples stay explicit, e.g. a server paused for the entire interval.
        double mean = rate(ticks.count, elapsed, target);
        String perf = ticks.count == 0 ? "tps=na mspt_p95=na mspt_max=na" :
            String.format(Locale.ROOT, "tps=%.2f mspt_p95=%.2f mspt_max=%.2f",
                mean, ticks.p95() / (double) MILLIS, ticks.max / (double) MILLIS);
        String rates = tps.count == 0 ? "tps_min=na tps_p95=na tps_max=na" :
            String.format(Locale.ROOT, "tps_min=%.2f tps_p95=%.2f tps_max=%.2f",
                tps.min / 1_000d, tps.p95() / 1_000d, tps.max / 1_000d);
        return " span_s=" + age(now) / SECOND + " ticks=" + ticks.count + " " + perf + " " + rates
            + " heap_p95_mib=" + (heap.count == 0 ? "na" : heap.p95())
            + " heap_peak_mib=" + (heap.count == 0 ? "na" : heap.max)
            + " slow_ticks=" + slowTicks + " departures=" + departures + " network_errors=" + errors;
    }

    void reset(long now) {
        started = now;
        elapsed = sliceNanos = 0;
        sliceTicks = slowTicks = departures = errors = 0;
        ticks.clear();
        tps.clear();
        heap.clear();
    }

    private static final class Samples {
        final long[] values;
        int count;
        long min = Long.MAX_VALUE;
        long max;

        Samples(int capacity) {
            values = new long[capacity];
        }

        void add(long value) {
            values[count++ % values.length] = value;
            min = Math.min(min, value);
            max = Math.max(max, value);
        }

        long p95() {
            var sorted = Arrays.copyOf(values, Math.min(values.length, count));
            Arrays.sort(sorted);
            return sorted[(sorted.length * 95 - 1) / 100];
        }

        void clear() {
            count = 0;
            min = Long.MAX_VALUE;
            max = 0;
        }
    }
}
