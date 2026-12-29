"""Print anonymous team-size and teammate aggregates from completed Trigger timelines."""
import argparse
from collections import Counter
from datetime import datetime, timedelta, timezone
from itertools import combinations
import json
from pathlib import Path
from statistics import median


def summarize(path, minimum, grace_ms):
    keep = {"game_started", "game_ended", "player_joined", "player_left", "player_team_changed"}
    events = []
    presence = {}
    with path.open(encoding="utf-8-sig") as file:
        for line in file:
            if not line.strip():
                continue
            row = json.loads(line)
            if row["type"] in keep:
                events.append(row)
            elif row["type"] == "trigger_presence":
                presence = row
    if not events or events[0]["type"] != "game_started" or events[-1]["type"] != "game_ended":
        return None
    game, end = events[0], events[-1]
    last_ticks = presence.get("ticks", 0)
    if game.get("modeId") != "trigger" or not last_ticks or end.get("reason") == "cancelled":
        return None
    teams = [t for t in ("blue", "red", "green") if t in end.get("scores", {})]
    if len(teams) < 2:
        return None
    # Presence counts game ticks only. A 20 TPS estimate excludes preparation.
    start = end["timestampMs"] - last_ticks * 50
    now = start
    live, roster, gone = {}, {}, {}
    kick = None
    peak = 0
    histogram = Counter()
    reconnects, arrivals = [], []

    def sizes(at, reserve=False):
        count = Counter(live.values())
        if reserve:
            count.update(roster[p] for p, left in gone.items() if at - left < grace_ms)
        return tuple(count[t] for t in teams)

    for row in events[1:]:
        when = row["timestampMs"]
        if when >= start and kick is None:
            kick = live.copy()
        if when > now:
            histogram[sizes(when)] += when - now
            now = when
        if row["type"] == "game_ended":
            break
        p = row["playerId"]
        if row["type"] == "player_left":
            if live.pop(p, None) in teams:
                gone[p] = when
            continue
        team = row.get("newTeam", row.get("team"))
        if team in teams:
            if p not in roster and when >= start and row["type"] == "player_joined":
                counts = sizes(when, reserve=True)
                safe = [t for t, n in zip(teams, counts) if n == min(counts)]
                arrivals.append(dict(before=counts, team=team, allowed=safe))
            if p in gone:
                reconnects.append(when - gone[p])
            live[p] = team
        else:
            live.pop(p, None)
        gone.pop(p, None)
        roster[p] = team
        peak = max(peak, len(live))

    if peak < minimum or not histogram or not kick:
        return None
    duration = sum(histogram.values())
    counts = Counter(kick.values())
    summary = dict(
        start_msk=datetime.fromtimestamp(game["timestampMs"] / 1000, timezone(timedelta(hours=3))).isoformat(timespec="seconds"),
        map=game["map"], teams=teams, scores=[end["scores"][t] for t in teams],
        at_kickoff=[counts[t] for t in teams], at_end=sizes(now),
        average=[round(sum(state[i]*ms for state, ms in histogram.items()) / duration, 2) for i in range(len(teams))],
        average_in_trigger=[round(sum(sides.get(team, {}).get("triggerTicks", 0)
                                      for sides in presence["players"].values())/last_ticks, 2) for team in teams],
        gap_at_least_two_percent=round(100*sum(ms for s, ms in histogram.items() if max(s)-min(s) >= 2)/duration, 1),
        arrivals=arrivals,
    )
    return summary, kick, {p: t for p, t in roster.items() if t in teams}, reconnects


def analyze(paths, minimum, grace_seconds):
    records = [r for p in paths if (r := summarize(p, minimum, grace_seconds*1000))]
    records.sort(key=lambda r: r[0]["start_msk"])
    old = {}
    delays = []
    games = []
    for summary, kick, roster, reconnects in records:
        if old:
            common = kick.keys() & old.keys()
            pairs = [(p, q) for p, q in combinations(common, 2) if old[p] == old[q]]
            summary["returners"] = len(common)
            summary["previous_pairs"] = len(pairs)
            summary["repeated_pairs"] = sum(kick[p] == kick[q] for p, q in pairs)
            summary["returners_by_old_team"] = sorted(Counter(old[p] for p in common).values(), reverse=True)
        old = roster
        delays.extend(reconnects)
        games.append(summary)
    arrivals = [a for g in games for a in g["arrivals"]]
    return dict(timelines=len(paths), games=games, arrivals=len(arrivals),
                outside_smallest=sum(a["team"] not in a["allowed"] for a in arrivals),
                reconnects=len(delays), median_seconds=round(median(delays)/1000, 1) if delays else None,
                reserved=sum(ms < grace_seconds*1000 for ms in delays), grace_seconds=grace_seconds)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="Local metrics folder or exported .ndjson files")
    root = Path(__file__).resolve().parents[1]
    example = root / "docs/matches/svo-velocity-config.json"
    if not example.exists():
        example = root / "examples/proxy/svo-velocity-config.json"
    config = json.loads(example.read_bytes())
    parser.add_argument("--minimum", type=int, default=config["publicGames"]["minReadyPlayers"])
    parser.add_argument("--grace-seconds", type=int, default=config["balance"]["reconnectGraceSeconds"])
    args = parser.parse_args()
    paths = sorted(set(args.directory.glob("*.ndjson")) | set(args.directory.glob("*/timeline.ndjson")))
    if not paths or args.minimum <= 0 or args.grace_seconds < 0:
        parser.error("Provide timeline files, a positive minimum and a nonnegative grace period")
    report = analyze(paths, args.minimum, args.grace_seconds)
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
