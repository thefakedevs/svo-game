"""Build the disposable Trigger practice map on an isolated local NeoForge installation.

Only maps.json and maps/trigger_training.zip go to the server. No existing saves,
player data, OP lists, credentials or server configs are imported.
"""
from argparse import ArgumentParser
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess as sp
from tempfile import TemporaryDirectory
import time
from uuid import uuid4
from zipfile import ZipFile, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parents[1]
NAME = "trigger_training"
WORLD = "svo_game"
SIDES = ("blue", "red", "green")
PROPERTIES = r"""server-ip=127.0.0.1
server-port=0
enable-query=false
enable-rcon=false
online-mode=true
level-name=svo_game
level-type=minecraft\:flat
level-seed=120026
generator-settings={"layers"\:[{"block"\:"minecraft\:bedrock","height"\:1},{"block"\:"minecraft\:dirt","height"\:126},{"block"\:"minecraft\:grass_block","height"\:1}],"biome"\:"minecraft\:plains"}
generate-structures=false
difficulty=peaceful
gamemode=survival
spawn-protection=0
spawn-animals=false
spawn-monsters=false
spawn-npcs=false
simulation-distance=4
view-distance=6
"""
SHOP = ROOT / "deploy/shop" / NAME / "svoshop.json"


def save(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", "utf-8")


def configure(root, source):
    if "eula=true" not in (source / "eula.txt").read_text().splitlines():
        raise ValueError("Provide a local test installation with the EULA accepted by its owner")
    for d in ("mods", "libraries", "kubejs/data"):
        shutil.copytree(source / d, root / d)
    shutil.copyfile(source / "eula.txt", root / "eula.txt")
    (root / "server.properties").write_text(PROPERTIES, "ascii")
    save(root / "kubejs/config/web_server.json", {"enabled": False})
    (root / "config/voicechat").mkdir(parents=True)
    (root / "config/voicechat/voicechat-server.properties").write_text(
        "port=0\nbind_address=127.0.0.1\n", "ascii")
    save(root / "svo_game_config.json", {"enabled": True, "testMode": True})
    catalog = json.loads((ROOT / "docs/maps-trigger.example.json").read_text("utf-8"))
    entry, = catalog["maps"]
    if entry["id"] != NAME or entry["archivePath"] != f"maps/{NAME}.zip":
        raise ValueError("Unexpected map catalog")
    entry["extractPath"] = WORLD
    save(root / "maps.json", catalog)
    info = json.loads((ROOT / "docs/mapinfo-trigger.example.json").read_text("utf-8"))
    info["extract_path"] = WORLD
    save(root / "mapinfo.json", info)
    (root / WORLD).mkdir(parents=True, exist_ok=True)
    shutil.copyfile(SHOP, root / WORLD / "svoshop.json")
    return entry["trigger"]["spawns"]


@contextmanager
def run(root, command, phase):
    log = root / (phase + ".log")
    with log.open("wb") as out:
        p = sp.Popen(command, cwd=root, stdin=sp.PIPE, stdout=out, stderr=sp.STDOUT,
                     creationflags=getattr(sp, "CREATE_NO_WINDOW", 0))
        pos = 0

        def send(*lines):
            p.stdin.write(("\n".join(lines) + "\n").encode())
            p.stdin.flush()

        def expect(regex, timeout=30):
            nonlocal pos
            end = time.monotonic() + timeout
            while True:
                data = log.read_text("utf-8", errors="replace")
                found = re.search(regex, data[pos:])
                if found:
                    pos += found.end()
                    return
                if p.poll() is not None or time.monotonic() >= end:
                    raise RuntimeError(f"Missing {regex}\n{data[-1250:]}")
                time.sleep(.2)

        try:
            expect(r"Done \(.*For help", 160)
            print(f"{phase} ready", flush=True)
            yield send, expect
            send("save-all flush", "stop")
            if p.wait(timeout=100) != 0:
                raise RuntimeError("NeoForge shutdown failed")
            data = log.read_text("utf-8", errors="replace")
            problem = re.search(r".*(?:Skipping invalid product|Unknown item |Unknown or incomplete command"
                                r"|Incorrect argument|[Pp]osition is not loaded|Too many blocks|not a valid block"
                                r"|Failed to load SvoShop|Invalid block|chunks are not loaded).*", data)
            if problem:
                raise RuntimeError(problem.group())
            shop = json.loads(SHOP.read_text("utf-8"))
            expected = f"Loaded {len(shop['tabs'])} tabs and {len(shop['spawnPlatforms'])} spawn platforms"
            if expected not in data or (root / WORLD / "svoshop.json").read_bytes() != SHOP.read_bytes():
                raise RuntimeError("World shop catalog not loaded")
        finally:
            if p.poll() is None:
                send("stop")
                try:
                    p.wait(timeout=80)
                except sp.TimeoutExpired:
                    p.terminate()
                    p.wait(timeout=40)


def layout(spawns):
    commands, checks = [], []

    def rect(x, z, width, depth, block, y=63, h=1):
        a, b = x + width - 1, z + depth - 1
        commands.append(f"fill {x} {y} {z} {a} {y+h-1} {b} {block}")

    def check(x, y, z, block):
        checks.append(f"if block {x} {y} {z} {block}")

    # Three equally long approaches, a square service road, a clear moving objective.
    for sign in (-1, 1):
        edge = sign * 118
        rect(-122, edge-4, 245, 9, "gray_concrete")
        rect(edge-4, -122, 9, 245, "gray_concrete")
        for t in range(-107, 108, 12):
            rect(t, edge, 4, 1, "white_concrete")
            rect(edge, t, 1, 4, "white_concrete")
        rect(116 if sign > 0 else -290, -5, 175, 11, "gray_concrete")
        for x in range(129, 288, 10):
            rect(sign*x-1, 0, 3, 1, "yellow_concrete")
        for z in (-102, 102):
            rect(sign*102-1, z-1, 3, 3, "yellow_concrete")
            rect(sign*102, z, 1, 1, "sea_lantern", 64, 2)
        for t in (-1, 1):
            # Paired low obstacles and a few taller concrete screens per quadrant.
            for x, z, w, d, h in ((29, 15, 7, 1, 1), (15, 29, 1, 7, 1),
                                  (48, 52, 9, 2, 2), (52, 48, 2, 9, 2),
                                  (37, 83, 7, 2, 1), (83, 37, 2, 7, 1),
                                  (76, 78, 3, 6, 2), (78, 76, 6, 3, 2)):
                rect(sign*x-w//2, t*z-d//2, w, d, "smooth_stone", 64, h)
            for x in (161, 225, 263):
                rect(sign*x-1, t*13-4, 3, 9, "stone_bricks", 64, 2)
                rect(t*13-4, x-1, 9, 3, "stone_bricks", 64, 2)
    rect(-5, 116, 11, 175, "gray_concrete")
    for z in range(129, 288, 10):
        rect(0, z-1, 1, 3, "yellow_concrete")
    check(118, 63, 0, "gray_concrete")
    check(0, 63, 0, "grass_block")
    check(-48, 65, 52, "smooth_stone")

    for side in SIDES:
        spawn = spawns[side]
        x, z = spawn["x"], spawn["z"]
        color = ("lime" if side == "green" else side) + "_concrete"
        rect(x-20, z-20, 41, 41, color)
        rect(x-18, z-18, 37, 37, "smooth_stone")
        # Covered terminal opposite a painted landing pad. All spawn points stay clear.
        rect(x-9, z-10, 19, 1, "stone_bricks", 64, 4)
        rect(x-9, z-10, 19, 9, color, 68)
        for dx in (-9, 9):
            rect(x+dx, z-2, 1, 1, "polished_andesite", 64, 4)
            rect(x+dx, z-2, 1, 1, "sea_lantern", 67)
        for dx in (-3, 3):
            rect(x+dx-1, z-5, 3, 1, "gray_concrete", 64)
            rect(x+dx, z-5, 1, 1, "svoshop:svo_shop[facing=north]", 65)
            rect(x+dx, z-5, 1, 1, "sea_lantern", 68)
            check(x+dx, 65, z-5, "svoshop:svo_shop[facing=north]")
        rect(x-7, z+3, 15, 15, "white_concrete")
        rect(x-6, z+4, 13, 13, "gray_concrete")
        rect(x-3, z+6, 1, 9, "yellow_concrete")
        rect(x+3, z+6, 1, 9, "yellow_concrete")
        rect(x-2, z+10, 5, 1, "yellow_concrete")
        for dx in (-17, 17):
            for dz in (-17, 17):
                rect(x+dx, z+dz, 1, 1, color, 64, 3)
                rect(x+dx, z+dz, 1, 1, "sea_lantern", 67)
        check(x, 63, z, "smooth_stone")
        check(x, 64, z, "air")
        check(x, 65, z, "air")
    return commands, checks


def build_map(root, java, spawns):
    commands, checks = layout(spawns)
    neo = f"@libraries/net/neoforged/neoforge/21.1.268/{'win' if os.name == 'nt' else 'unix'}_args.txt"
    vm = ["-Xms512m", "-Xmx4G", "-XX:ActiveProcessorCount=4", "-Dfile.encoding=UTF-8", neo]
    # The Java launcher expands a single argument file, never nested @files.
    (root / "neoforge_args.txt").write_text(
        "\n".join(vm[:-1]) + "\n" + (root / neo[1:]).read_text("utf-8") + "\n", "utf-8")
    with run(root, [java, *vm, "nogui"], "construct") as (send, expect):
        send("gamerule doDaylightCycle false", "gamerule doWeatherCycle false", "weather clear",
             "time set noon", "gamerule doMobSpawning false", "gamerule logDamageToChat false",
             "gamerule svoMapSyncTeamMarkers true", "gamerule showSvoBalanceHud true",
             "gamerule svoMapAllowMarkers true", "gamerule svoMapShowTeammates true", "gamerule svoMapHotkey true",
             "forceload add -124 -124 124 124", "forceload add -341 -24 -125 24",
             "forceload add 125 -24 341 24", "forceload add -24 125 24 341")
        # Wait for actual loaded chunks before issuing fills.
        samples = [(x, z) for x in range(-128, 128, 16) for z in range(-128, 128, 16)]
        for t in range(128, 348, 16):
            for f in range(-32, 32, 16):
                samples.extend([(t, f), (-t-1, f), (f, t)])
        for i in range(0, len(samples), 60):
            chunk = " ".join(f"if loaded {x} 63 {z}" for x, z in samples[i:i+60])
            for attempt in range(60):
                send(f"execute {chunk} run say Ready{i}!")
                try:
                    expect(f"Ready{i}!", 1)
                    break
                except RuntimeError:
                    if attempt == 59:
                        raise
        for i in range(0, len(commands), 40):
            send(*commands[i:i+40], f"say Batch{i}!")
            expect(f"Batch{i}!")
        for i, cond in enumerate(checks):
            send(f"execute {cond} run say Confirm{i}!")
            expect(f"Confirm{i}!", 5)
        print(f"PASS {len(commands)} edits, {len(checks)} block checks", flush=True)
        send("forceload remove all", "svomap render tactical -500 -500 500 500 2")
        expect("Common map rendered: tactical", 300)
    world = root / WORLD
    image = world / "svocraft/maps/map.png"
    digest = hashlib.sha256(image.read_bytes()).hexdigest()
    if (struct.unpack(">II", image.read_bytes()[16:24]) != (2000, 2000)
            or digest not in (image.parent / "map.json").read_text("utf-8")):
        raise ValueError("Invalid tactical map")
    archive = root / "maps" / (NAME + ".zip")
    archive.parent.mkdir()
    with ZipFile(archive, "w", ZIP_DEFLATED, compresslevel=5) as z:
        for name in ("level.dat", "svoshop.json", "svocraft/maps/map.png", "svocraft/maps/map.json"):
            z.write(world / name, name)
        for file in sorted((world / "region").glob("r.*.*.mca")):
            z.write(file, file.relative_to(world).as_posix())
    print(f"PASS tactical map 2000x2000 {digest}, archive {archive.stat().st_size} bytes", flush=True)
    return archive


def check_template(root, java, jar):
    tool = [java, "-Dfile.encoding=UTF-8", "-jar", str(jar)]
    for count in (2, 3):
        sp.run([*tool, "--check", NAME, str(count)], cwd=root, check=True, timeout=60)
    # Exercise the real panel launcher on the isolated scratch world, with network services off.
    (root / WORLD / ".svo-disposable").write_text(WORLD)
    spec = dict(matchId=str(uuid4()), modeId="trigger", mapId=NAME,
                roster={"sides": [{"id": k} for k in SIDES]})
    save(root / "svo.json.lock", dict(map_to_load=NAME, mode_id="trigger", wipe=True, match_boot_spec=spec))
    with run(root, [*tool, "--serve", "nogui"], "reopen") as (send, expect):
        if json.loads((root / "svo.json.lock").read_text())["wipe"]:
            raise RuntimeError("The launcher did not install the requested world")
        if list(root.glob(".svo-backup-*")) or list(root.glob(".svo-load-*")):
            raise RuntimeError("Stale disposable world")
        for side, x, z in [("blue", -310, 0), ("red", 310, 0), ("green", 0, 310)]:
            for team in SIDES:
                verdict = "ALLOWED" if team == side else "FORBIDDEN"
                send(f"svomap bounds check {team} {x} 64 {z}")
                expect(f"SVO bounds {NAME} {team} {verdict} safezone=true")
        send("svomap bounds check red 503 64 0")
        expect(f"SVO bounds {NAME} red OUTSIDE safezone=false")
        send("forceload query", "say ChecksDone")
        expect("ChecksDone")
    print("PASS clean panel install, world shop, 3 friendly and 6 enemy base checks, outer bound", flush=True)


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--server", required=True, type=Path, help="Local NeoForge 21.1.268 test installation")
    parser.add_argument("--output", required=True, type=Path, help="New or empty local directory")
    parser.add_argument("--java", default="java")
    parser.add_argument("--prepare", type=Path, default=ROOT / "build/velocity4/svo-prepare-map-1.2.0-test.1.jar")
    args = parser.parse_args()
    output = args.output.resolve()
    if output.exists() and any(output.iterdir()):
        parser.error("Use an empty output directory")
    jar = args.prepare.resolve(strict=True)
    with TemporaryDirectory(prefix="svo-practice-", dir=ROOT / "build") as tmp:
        root = Path(tmp)
        spawns = configure(root, args.server.resolve(strict=True))
        archive = build_map(root, args.java, spawns)
        check_template(root, args.java, jar)
        (output / "maps").mkdir(parents=True)
        for file in (archive, root / "maps.json", root / WORLD / "svocraft/maps/map.png"):
            dest = output / "maps" if file == archive else output
            shutil.copyfile(file, dest / file.name)
        print("PASS deliver maps.json and maps/trigger_training.zip only. SHA-256",
              hashlib.sha256(archive.read_bytes()).hexdigest())


if __name__ == "__main__":
    main()
