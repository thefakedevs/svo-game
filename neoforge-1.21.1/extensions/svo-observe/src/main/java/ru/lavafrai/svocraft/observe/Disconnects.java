package ru.lavafrai.svocraft.observe;

import static ru.lavafrai.svocraft.observe.TickWindow.SECOND;

/** Counts connection events and net population loss. No player or connection identifiers are retained. */
final class Disconnects {
    enum Kind { NETWORK, PEER, OTHER }

    static Kind classify(String reasonKey) {
        // A proxy transfer and an unexpected TCP close can both produce endOfStream.
        // Keep ambiguous bursts separate from explicit transport errors.
        if (reasonKey == null || reasonKey.equals("disconnect.endOfStream")) return Kind.PEER;
        return switch (reasonKey) {
            case "disconnect.timeout", "disconnect.genericReason" -> Kind.NETWORK;
            default -> Kind.OTHER;
        };
    }

    record Burst(int lost, int peak, int transportErrors) {}

    private static final long WINDOW = 10 * SECOND;
    private static final int CAPACITY = 8;
    private final long[] departedAt = new long[CAPACITY];
    private final int[] population = new int[CAPACITY];
    private final boolean[] errors = new boolean[CAPACITY];
    private int size, next;

    Burst add(long now, int onlineBefore, Kind kind) {
        if (kind == Kind.OTHER) return null;
        departedAt[next] = now;
        population[next] = onlineBefore;
        errors[next] = kind == Kind.NETWORK;
        next = (next + 1) % CAPACITY;
        size = Math.min(size + 1, CAPACITY);
        int recent = 0, peak = 0, confirmed = 0;
        for (int i = 0; i < size; i++) {
            if (now - departedAt[i] > WINDOW) continue;
            recent++;
            peak = Math.max(peak, population[i]);
            if (errors[i]) confirmed++;
        }
        // Rapid reconnects by a single player must not look like a server-wide outage.
        int lost = Math.min(recent, peak - Math.max(0, onlineBefore - 1));
        if (lost < 3 || (lost < CAPACITY && lost * 10 < peak * 3)) return null;
        return new Burst(lost, peak, confirmed);
    }
}
