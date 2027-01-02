package ru.lavafrai.svocraft.entry;

import java.time.LocalTime;

/** Brief crossfades before each local time boundary. */
public final class PanoramaSchedule {
    public enum Phase {
        NIGHT("00", 22, 0), PREDAWN("05", 4, 45), SUNRISE("06", 6, 0),
        MORNING("09", 8, 0), NOON("12", 11, 30), AFTERNOON("15", 14, 30),
        SUNSET("18", 17, 30), TWILIGHT("20", 19, 30);

        public final String folder;
        private final int start;

        Phase(String folder, int hour, int minute) {
            this.folder = folder;
            this.start = hour * 3600 + minute * 60;
        }
    }

    public record Selection(Phase current, Phase next, float blend) {}

    private static final int DAY = 24 * 3600;
    private static final int TRANSITION = 10 * 60;
    private static final Phase[] PHASES = Phase.values();

    private PanoramaSchedule() {}

    public static Selection at(LocalTime time) {
        double now = time.toSecondOfDay() + time.getNano() / 1_000_000_000.0;
        Phase current = Phase.NIGHT;
        for (Phase phase : PHASES) {
            if (phase != Phase.NIGHT && now >= phase.start && now < Phase.NIGHT.start) {
                current = phase;
            }
        }
        Phase next = PHASES[(current.ordinal() + 1) % PHASES.length];
        double remaining = next.start - now;
        if (remaining <= 0) remaining += DAY;
        if (remaining >= TRANSITION) return new Selection(current, current, 0);
        float progress = (float) (1 - remaining / TRANSITION);
        float blend = progress * progress * (3 - 2 * progress);
        return new Selection(current, next, blend);
    }
}
