package dev.svolobby;

import java.util.*;
import static dev.svolobby.Round.Step.*;

/** A read-only view of a single response. No local round advancement, vote simulation or matchmaking. */
final class Round {
    enum Step { GATHER, VOTING, DRAFT, LOADING, LIVE, RESULTS, CLOSED, UNAVAILABLE }
    record Option(String id, String name, String mode, int teams) {
        Ballot.Choice choice() {
            String label = switch (mode) { case "ctf" -> "CTF"; case "trigger" -> "Триггер"; default -> mode; };
            return new Ballot.Choice(id, name.split(" · ", 2)[0], label, teams);
        }
    }
    record Side(String id, String name, List<SquadList.Player> players) {}
    record Result(String winnerId, Map<String, Integer> scores, String reason) {}
    record State(String phase, boolean publicGamesEnabled, int readyCount, int minimum,
                 boolean ready, List<String> actions, String votingId, Long closesAtMs, List<Option> options,
                 String selected, String matchId, Option match, String team, boolean committed, boolean queued,
                 Map<String, Integer> teamSizes, Boolean matchPublic, Long autoStartMs, Result result,
                 Map<String, Integer> voteCounts, List<String> joinableTeams) {}
    record Snapshot(long now, State state, List<Side> teams, long opening, String error) {}

    final Step phase;
    final Snapshot snapshot;
    final State state;
    final int style = 2;
    final List<Side> sides;
    final Ballot ballot;
    final Ballot.Choice match;
    final int pick, side, minimum;
    final boolean ready, queued;
    final int[] totals;
    final long received, confirmed;
    final int stamp;

    Round(Snapshot event, Round old) {
        snapshot = event;
        received = System.nanoTime();
        state = Objects.requireNonNull(event.state);
        minimum = Math.max(1, state.minimum);
        ready = state.ready;
        queued = state.queued;
        confirmed = ready && old != null && old.ready ? old.confirmed : received;
        sides = event.teams == null ? List.of() : event.teams;
        if (sides.size() > 3) throw new IllegalArgumentException("Invalid sides");
        match = state.match == null ? null : state.match.choice();
        int assigned = -1;
        for (int i = 0; i < sides.size(); i++) if (sides.get(i).id.equals(state.team)) assigned = i;
        side = assigned;
        var options = state.options;
        ballot = options != null && !options.isEmpty() && options.size() <= Ballot.LIMIT
            ? new Ballot(options.stream().map(Option::choice).toArray(Ballot.Choice[]::new)) : null;
        totals = new int[ballot == null ? 0 : ballot.count];
        int selected = -1;
        for (int i = 0; i < totals.length; i++) {
            String id = ballot.options[i].id();
            if (id.equals(state.selected)) selected = i;
            totals[i] = state.voteCounts.getOrDefault(id, 0);
        }
        pick = selected;
        phase = switch (state.phase) {
            case "LOBBY" -> state.publicGamesEnabled ? GATHER : CLOSED;
            case "VOTING" -> ballot == null ? UNAVAILABLE : VOTING;
            case "DRAFT", "STARTING", "IN_GAME", "FINISHING" -> {
                if (!Boolean.TRUE.equals(state.matchPublic) || match == null || sides.isEmpty()) yield UNAVAILABLE;
                yield switch (state.phase) {
                    case "DRAFT" -> DRAFT;
                    case "STARTING" -> LOADING;
                    case "IN_GAME" -> LIVE;
                    default -> RESULTS;
                };
            }
            default -> UNAVAILABLE;
        };
        stamp = Objects.hash(state, sides, event.opening);
    }
    long now() { return snapshot.now + (System.nanoTime() - received) / 1_000_000; }
    long screenTime() { return Math.floorMod(now(), 86_400_000L); }
    int openingSeconds() { return snapshot.opening == 0 ? -1 : remaining(snapshot.opening); }
    int remaining(Long end) { return end == null ? 0 : (int)Math.clamp((end - now() + 999) / 1000, 0L, 86400L); }
    int seconds() { return remaining(phase == VOTING ? state.closesAtMs : state.autoStartMs); }
    String clock() {
        if (phase != VOTING && (state.autoStartMs == null || state.autoStartMs <= 0)) return "";
        return String.format(Locale.ROOT, "%02d:%02d", seconds() / 60, seconds() % 60);
    }
    boolean justReady() { return ready && System.nanoTime() - confirmed < 3_000_000_000L; }
    boolean has(String action) { return state.actions.contains(action); }
    int totalReady() { return state.readyCount; }
    boolean canWithdraw() { return ready && has("READY"); }
    boolean canVote() { return phase == VOTING && has("VOTE") && seconds() > 0; }
    boolean canJoin() { return has("JOIN") && state.matchId != null; }
    int teams() { return sides.size(); }
    int[] votes() { return totals; }
    int leader() {
        int high = Arrays.stream(totals).max().orElse(0), win = -1;
        if (high == 0) return -1;
        for (int i = 0; i < totals.length; i++) if (totals[i] == high) {
            if (win >= 0) return -1;
            win = i;
        }
        return win;
    }
    int size(int index) { return sides.get(index).players.size(); }
    int[] sizes() { return sides.stream().mapToInt(s -> s.players.size()).toArray(); }
    String label(int index) { return sides.get(index).name; }
    List<SquadList.Group> groups(int index) { return SquadList.groups(sides.get(index).players); }
    int color(int index) {
        return switch (sides.get(index).id) {
            case "blue", "defense" -> 0xff80b8eb;
            case "red", "attack" -> 0xffed887e;
            case "green" -> 0xffa0cf86;
            default -> 0xffdbe3e3;
        };
    }
    boolean allowed(int index) {
        return phase == LIVE && canJoin() && index >= 0 && index < teams() &&
            state.joinableTeams.contains(sides.get(index).id);
    }
    boolean resultScores() {
        return phase == RESULTS && state.result != null && sides.stream().allMatch(s -> state.result.scores.containsKey(s.id));
    }
    int result(int index) { return state.result.scores.get(sides.get(index).id); }
}
