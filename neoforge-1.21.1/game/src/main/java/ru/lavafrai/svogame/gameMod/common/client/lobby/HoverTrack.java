package ru.lavafrai.svogame.gameMod.common.client.lobby;

/**
 * One normalized playhead per card. Camera easing is baked into the rendered frames.
 * Only a mid-flight reversal needs a short velocity transition.
 */
public final class HoverTrack {
    private double start, speed, turnMs;
    private boolean forward;
    private long since;
    private int duration = 1;

    private double direction() { return forward ? 1 : -1; }

    public double position(long now) {
        double elapsed = Math.max(0, now - since);
        double ramp = Math.min(elapsed, turnMs);
        double delta = direction() * elapsed;
        if (turnMs > 0) delta += (speed - direction()) * ramp * (1 - ramp / (2 * turnMs));
        return Math.clamp(start + delta / duration, 0.0, 1.0);
    }

    private double velocity(long now, double position) {
        if (position <= 0 || position >= 1) return 0;
        if (turnMs <= 0 || now - since >= turnMs) return direction();
        return speed + (direction() - speed) * Math.max(0, now - since) / turnMs;
    }

    public double sample(boolean hovered, long now, int durationMs) {
        double current = position(now);
        if (forward != hovered) {
            speed = velocity(now, current);
            duration = Math.max(1, durationMs);
            double distanceToEdge = speed > 0 ? 1 - current : current;
            turnMs = speed == 0 ? 0 : Math.min(72, 2 * duration * distanceToEdge);
            start = current;
            since = now;
            forward = hovered;
        }
        return current;
    }
}
