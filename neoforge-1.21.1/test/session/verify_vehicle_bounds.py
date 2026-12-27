"""Verify loopback vehicle sessions using server positions, damage and the two real HUDs."""
import argparse
import json
import re
from collections import Counter, defaultdict
from pathlib import Path
from typing import NamedTuple

B, S = PLAYERS = ("Berkut", "Sokol")
SPAWNS = ((272.5, 0.5, -9.5), (-193.5, -2.5, -570.5))


def check(ok, label):
    if not ok:
        raise ValueError(label)


class Position(NamedTuple):
    seat: str  # Vehicle type when the row identifies the vehicle itself.
    hp: float
    alive: bool
    x: float
    y: float
    z: float

    @property
    def outside(self):
        return not (-512 <= self.x < 416 and -720 <= self.z < 256)


def read(path):
    return path.read_text(encoding="utf-8-sig", errors="replace")


def positions(log):
    traces = defaultdict(dict)
    for tag, tick, data in re.findall(r"^LAB POS (\w+) (\d+) (.+)", log, re.M):
        frame = {}
        for pair in data.split():
            actor, raw = pair.split("=")
            seat, hp, flag, x, y, z = raw.split(",")
            # The probe records isRemoved for the vehicle and isAlive for each player.
            alive = flag == ("false" if actor == "v" else "true")
            frame[actor] = Position(seat, float(hp), alive, float(x), float(y), float(z))
        check(int(tick) not in traces[tag], f"{tag}: duplicate tick {tick}")
        traces[tag][int(tick)] = frame
    return dict(traces)


def hud(log, name):
    """Check all uninterrupted countdowns, including those cancelled before timeout."""
    clocks = []
    active = None
    pattern = (r"SESSION BOUNDS \d+ HudState\(active=(true|false), forbidden=(true|false), "
               r"remainingMillis=(\d+), totalMillis=(\d+), outsideElapsedMillis=(\d+),.*?mounted=(true|false)")
    for on, forbidden, remaining, total, elapsed, mounted in re.findall(pattern, log):
        if on == "false":
            # Update and clear may be handled in one client tick. The fade stores the
            # final active packet's timing even if no frame showed it in isolation.
            if active and int(total) == 10000 and int(elapsed) == 250 * len(active):
                check(int(remaining) + int(elapsed) == 10000, f"{name}: invalid fade timing")
                active.append((forbidden == "true", mounted == "true"))
            active = None
            continue
        if active is None:
            active = []
            clocks.append(active)
        spent = 250 * len(active)
        check(int(total) == 10000 and int(elapsed) == spent and int(remaining) == 10000 - spent,
              f"{name}: discontinuous countdown {len(clocks)} at {remaining} ms")
        active.append((forbidden == "true", mounted == "true"))
    check(clocks and active is None, f"{name}: no HUD samples or stale warning")
    return clocks


def violation(tag, p):
    if tag == "mi_base_timeout":
        return -199 <= p.x < -189 and -579 <= p.z < -563 and -64 <= p.y < 320
    return p.outside or (p.seat == "-1" and not -20 <= p.y < 71)


def validate_deaths(log, traces, expected, both_blue):
    deaths = re.findall(r"^LAB DEATH (\w+) (\d+) (\w+) (\w+) mounted=(\w+)", log, re.M)
    victims = Counter((tag, name) for tag, _, name, _, _ in deaths)
    check(victims == Counter((tag, name) for tag, crew in expected.items() for name in crew),
          f"wrong penalties {victims}")
    check(len(deaths) == log.count("[bounds] Timeout player="), "unmatched timeout")
    for tag, raw, name, cause, mounted in deaths:
        end = int(raw)
        frames = traces[tag]
        start = end
        while start - 1 in frames and violation(tag, frames[start - 1][name]):
            start -= 1
        check(start > min(frames) and end - start == 200 and violation(tag, frames[end][name]),
              f"{tag} {name}: expected 200 ticks, got {end - start}")
        check(cause == "BoundsPenaltySource" and mounted == "false", f"{tag}: death source/dismount")
        before, after = frames[end], frames[end + 1]
        check(before[name].alive and not after[name].alive and after[name].seat == "-1",
              f"{tag} {name}: not dead and detached on next sample")
        check(after["v"].alive and before["v"].hp == after["v"].hp > 0,
              f"{tag} {name}: vehicle damaged or removed")
        # A trace gap around the first respawn is covered by the dedicated post-respawn sample.
        recovery = traces["after_expiry"] if tag == "bmp_outback" else frames
        last = next((f[name] for i, f in recovery.items() if i > end and f[name].alive), None)
        spawn = SPAWNS[0 if tag in both_blue else PLAYERS.index(name)]
        check(last and last.seat == "-1" and last[3:] == spawn,
              f"{tag} {name}: wrong spawn {last} expected {spawn}")
        print(f"  {tag:18} {name:7} {start:5} -> {end:5}   +{end - start} ticks, respawn OK")
    return victims


def session(root, expected, both_blue=()):
    game = root / "game"
    log = read(game / "test.out")
    check("Starting Minecraft server on 127.0.0.1:" in log and "LAB ERROR" not in log,
          f"{root}: not a clean local probe session")
    check(not any(op["name"].casefold() in {B.casefold(), S.casefold()}
                  for op in json.loads(read(game / "ops.json"))), "operator")
    check(json.loads(read(game / "svo_game_config.json"))["ctf"]["outOfBoundsSeconds"] == 10, "timeout")
    m = json.loads(read(game / "mapinfo.json"))
    check(m["map_id"] == "svo_void" and [m["bounds"][k] for k in ("x1", "x2", "y1", "y2", "z1", "z2")]
          == [-512, 415, -20, 70, -720, 255], "different map or bounds")
    traces = positions(log)
    print(root.name, len(traces), "traces")
    victims = validate_deaths(log, traces, expected, both_blue)
    clocks = {}
    for name in PLAYERS:
        clocks[name] = hud(read(root / name / "test.out"), name)
        expired = [c for c in clocks[name] if len(c) == 40]
        check(len(expired) == sum(actor == name for _, actor in victims.elements()),
              f"{root} {name}: different number of server penalties and full HUD countdowns")
        check(sum(c[0][0] for c in expired) == victims["mi_base_timeout", name],
              f"{name}: wrong timeout reason on HUD")
    print("  HUD sequences cleared:", *(f"{name}={len(clocks[name])}" for name in PLAYERS))
    return log, traces, clocks


def values(traces, tag, name):
    return [frame[name] for frame in traces[tag].values()]


def matrix(root):
    expected = {"bmp_outback": PLAYERS, "mi_expire": PLAYERS, "mcsp_transfer": PLAYERS,
                "mi_base_timeout": (B,), "ctf_ah_timeout": PLAYERS, "ctf_partial": (S,)}
    log, traces, _ = session(root, expected, {"bmp_outback", "mi_expire", "mcsp_transfer"})
    for tag in ("bmp_return", "mi_return", "ju_north", "ju_west", "ju_free", "ctf_ah_return", "ctf_m1"):
        for name in PLAYERS:
            track = values(traces, tag, name)
            check(not track[0].outside and not track[-1].outside and
                  any(p.outside and p.seat != "-1" for p in track), f"{tag}: no round trip for {name}")
    split = [r for r in traces["ctf_partial"].values() if r[S].outside and r[S].seat == "1"]
    check(len(split) >= 200 and all(not r[B].outside and r[B].seat == "0" for r in split),
          "driver must remain safe at the edge")
    for actor, change in ((B, "-1"), (S, "2")):
        track = values(traces, "mcsp_transfer", actor)
        check(any(p.seat == change and p.outside and p.alive for p in track),
              f"missed seat change or dismount for {actor}")
    for tag, side in (("mcsp_high", 1), ("mcsp_low", -1), ("ctf_m1_high", 1),
                      ("mi_high", 1), ("ju_high", 1), ("ctf_ah_high", 1)):
        for actor in PLAYERS:
            samples = [p for p in values(traces, tag, actor) if p.seat != "-1"
                       and (p.y >= 71 if side > 0 else p.y < -20)]
            check(len(samples) >= 200 and all(p.alive for p in samples), f"{tag}: short dwell")
    for tag, heights in (("foot_upper", {70, 71}), ("foot_lower", {-21, -20})):
        check(heights.issubset({p.y for p in values(traces, tag, S)}), f"{tag}: missing foot control")
    check(all(f"svo_void {side} ALLOWED safezone=true" in log for side in ("attack", "defense")),
          "CTF safezone probes changed")
    print("  Observed: SBW ground vehicles remain safe above AND below ordinary Y bounds.")


def over_base(log, traces, tag, name):
    cockpit = values(traces, tag, name)
    check(f"LAB ENGINE {tag} " in log and re.search(rf"LAB ENGINE {tag} \d+ forward=true power=0\.12 ", log),
          f"{tag}: no normal engine input")
    check(cockpit[0].y <= 70 and max(p.y for p in cockpit) > 320, f"{tag}: incomplete climb")
    return [p for p in cockpit if 267 <= p.x < 279 and -12 <= p.z < -3 and p.seat != "-1"]


def climb(root):
    log, traces, clocks = session(root, {"mi_north": PLAYERS})
    under = over_base(log, traces, "mi_under", S)
    over = over_base(log, traces, "mi_over", S)
    edge = over_base(log, traces, "mi_transition", S)
    check(len(under) >= 40 and max(p.y for p in under) < 320, "low pass missed base")
    check(len(over) >= 40 and min(p.y for p in over) > 320, "high pass missed base")
    for actor, expected in ((B, []), (S, [under, edge])):
        alerts = [c for c in clocks[actor] if c[0] == (True, True)]
        check(len(alerts) == len(expected), f"unexpected forbidden HUD for {actor}")
        for clock, path in zip(alerts, expected):
            check(len(clock) == (sum(p.y < 320 for p in path) + 4) // 5, "wrong base warning length")
    print(f"  Observed: base warning ended between Y={max(p.y for p in edge if p.y < 320):.3f} "
          f"and {min(p.y for p in edge if p.y >= 320):.3f} inside base X/Z.")


def full_distance(root):
    log, traces, clocks = session(root, {"drop24": (B,), "drop24_low": (B,),
                                        "mcsp24": PLAYERS, "ctf24_north": PLAYERS})
    props = read(root / "game/server.properties").splitlines()
    check({"simulation-distance=24", "view-distance=24"}.issubset(props), "not at 24/24")
    check("No force loaded chunks" in log and not re.search(r"Marked .*to be force loaded", log),
          "check forced chunks")
    high = values(traces, "drop24", B)
    falling = high[:next(i for i, p in enumerate(high) if not p.alive)]
    check(all(not p.outside and p.y >= 71 for p in falling),
          "unexpected XZ exit during high jump")
    check(falling[0].seat == "1" and falling[-1].seat == "-1", "high jump dismount")
    canopies = [float(y) for y in re.findall(r"SESSION CANOPY true y=([\d.]+)", read(root / B / "test.out"))]
    check(any(y > 300 for y in canopies) and any(y < 71 for y in canopies), "chute not open")
    landing = values(traces, "drop24_land", B)
    check(landing[-1].y == 60 and landing[-1].hp == 20 and landing[-1].alive, "low jump landing")
    check(any(p.seat == "-1" and p.y > 100 for p in landing), "no airborne exit")
    check(all(not p.outside for p in landing), "horizontal exit during safe landing")
    drift = values(traces, "drop24_low", B)
    check(any(p.y < 71 and not p.outside and p.alive and p.seat == "-1" for p in drift)
          and any(p.z >= 256 and p.alive for p in drift), "parachute drift not tested")
    check(any(c[0] == (False, False) and len(c) == 40 for c in clocks[B]), "no descent warning")
    for actor in PLAYERS:
        north = [p for p in values(traces, "ctf24_north", actor) if p.outside]
        check(north and north[0].y > 320, f"{actor}: high CTF exit not covered")
        back = values(traces, "mcsp24_back", actor)
        check(any(p.outside for p in back) and not back[-1].outside and back[-1].alive,
              f"{actor}: did not return under own power")
    print("  Observed: deployed parachute does not exempt the player from the ordinary ceiling.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ("matrix", "climb", "full_distance"):
        parser.add_argument(key, type=Path)
    args = parser.parse_args()
    matrix(args.matrix)
    climb(args.climb)
    full_distance(args.full_distance)
    print("PASS log consistency. Observed height rules are findings, not proposed gameplay requirements.")
