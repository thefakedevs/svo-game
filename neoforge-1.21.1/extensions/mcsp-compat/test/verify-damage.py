from pathlib import Path
import json, hashlib, subprocess, shutil, re, time, zipfile

# Use a fresh world and the libraries from the project's local dedicated test installation.
root = Path(__file__).resolve().parents[2] / "superb-extras/build"
source = root.parents[1] / "game-suite/build/dedicated"
compat = root.parents[1] / "mcsp-compat/build/svomcspcompat-0.1.2-1.21.1-neoforge.jar"
extras = root / "superb_extras-1.2.0-test.5-1.21.1-neoforge.jar"
work = root / time.strftime("fire-dedicated-%Y%m%d-%H%M%S")
assert compat.is_file() and extras.is_file()
work.mkdir()
print(work, flush=True)
shutil.copytree(source / "libraries", work / "libraries")
shutil.copytree(source / "kubejs/data", work / "kubejs/data")
(work / "kubejs/config").mkdir()
(work / "kubejs/config/web_server.json").write_text(json.dumps({"enabled": False}))
(work / "config/voicechat").mkdir(parents=True)
(work / "config/voicechat/voicechat-server.properties").write_text("port=0\nbind_address=127.0.0.1\n")
(work / "svo_game_config.json").write_text(json.dumps(dict(enabled=True, testMode=True)))
for name in ("server.properties", "eula.txt"):
    shutil.copyfile(source / name, work / name)
assert (work / "eula.txt").read_text().strip() == "eula=true"
mods = work / "mods"
mods.mkdir()
for jar in (source / "mods").glob("*.jar"):
    if not jar.name.startswith(("svomcspcompat-", "superb_extras-", "doggiesnewvehicle-", "itv1_sbw_civilian_pack-")):
        shutil.copyfile(jar, mods / jar.name)
for jar in (extras, compat):
    staged = mods / jar.name
    shutil.copyfile(jar, staged)
    print("SHA256", hashlib.sha256(staged.read_bytes()).hexdigest(), staged.name, flush=True)
jars = sorted(jar.name for jar in mods.glob("*.jar"))
assert len(jars) == 39, jars
print("mods", len(jars), flush=True)
(work / "mods.txt").write_text("\n".join(jars) + "\n")
with zipfile.ZipFile(next(mods.glob("MCSP-*.jar"))) as addon:
    names = sorted((Path(f).stem for f in addon.namelist() if f.startswith("data/mcsp/sbw/vehicles/") and f.endswith(".json")), key=lambda name:(not name.startswith("tos_1a_"), name))
assert len(names) == len(set(names)) == 37
assert names[:2] == ["tos_1a_green","tos_1a_tricolor"]
targets = {name:(8.5 + 16*(i%7), 8.5 + 16*(i//7)) for i,name in enumerate(names)}
def selector(name):
    return f"@e[type=mcsp:{name},tag=test_{name},limit=1]"

def run(stage, damage, saved=None):
    for line in ["server-ip=127.0.0.1", "server-port=0", "enable-rcon=false", "enable-query=false"]:
        assert line in (work / "server.properties").read_text().splitlines()
    assert not json.loads((work / "kubejs/config/web_server.json").read_text())["enabled"]
    assert "bind_address=127.0.0.1" in (work / "config/voicechat/voicechat-server.properties").read_text().splitlines()
    log = work / (stage + ".out")
    args = ["java","-Xms512m","-Xmx3000m","-XX:ActiveProcessorCount=4","-Dfile.encoding=UTF-8","@libraries/net/neoforged/neoforge/21.1.268/win_args.txt","nogui"]
    with log.open("wb") as stream:
        p = subprocess.Popen(args,cwd=work,stdout=stream,stderr=subprocess.STDOUT,stdin=subprocess.PIPE,creationflags=subprocess.CREATE_NO_WINDOW)
        print(stage, p.pid, flush=True)
        def send(*lines):
            p.stdin.write(("\n".join(lines)+"\n").encode())
            p.stdin.flush()
        def wait(pattern, timeout=20):
            end = time.monotonic() + timeout
            while time.monotonic() < end:
                body = log.read_text("utf-8", errors="replace")
                if match := re.search(pattern, body):
                    return match
                if p.poll() is not None:
                    break
                time.sleep(0.2)
            print(body[-1500:])
            raise RuntimeError("Missing "+pattern)
        try:
            wait(r"Done \(.*For help", 160)
            if stage == "spawn":
                send("forceload add 0 0 111 95", "gamerule doMobSpawning false", "gamerule doDaylightCycle false", "time set noon")
            checks = " ".join(f"if loaded {int(x)} -60 {int(z)}" for x,z in targets.values())
            for _ in range(50):
                send(f"execute {checks} run say SVO GRID LOADED")
                time.sleep(0.25)
                if "SVO GRID LOADED" in log.read_text("utf-8", errors="replace"):
                    break
            wait("SVO GRID LOADED")
            if stage == "spawn":
                # SBW treats a null damage source and a null driver as a self-hit.
                send('summon minecraft:marker 0 -59 0 {Tags:["mcsp_probe"]}')
                send(*(f'summon mcsp:{name} {x} -60 {z} {{Tags:["test_{name}"]}}' for name,(x,z) in targets.items()))
            time.sleep(2)
            # MCSP applies armor as both a multiplier and a flat reduction.
            amount = 30 if stage == "spawn" else 80
            for name,(x,z) in targets.items():
                target = selector(name)
                send(f"say SVO BEGIN {name}",
                     f"data get entity {target} UUID",
                     f"data get entity {target} Health",
                     f"say SVO DAMAGE {name} {damage}",
                     f"damage {target} {amount} {damage} by @e[type=minecraft:marker,tag=mcsp_probe,limit=1]",
                     f"data get entity {target} Health",
                     f"say SVO END {name}")
            send("say SVO ALL CHECKED")
            wait("SVO ALL CHECKED", 45)
            ids, hp, failures = {}, {}, []
            body = log.read_text("utf-8", errors="replace")
            with (work / f"{stage}.tsv").open("w") as rows:
                print("ID\tUUID\tbefore\tafter\tdamage type\tcheck",file=rows)
                for name in targets:
                    part = body.split(f"SVO BEGIN {name}\n",1)[-1].split(f"SVO END {name}\n",1)[0]
                    vals = re.findall(r"has the following entity data: (.*)",part)
                    if len(vals)!=3 or not vals[0].startswith("[I;"):
                        failures.append((name,vals))
                        print(name, "Missing values", vals, flush=True)
                        continue
                    ids[name] = vals[0]
                    before, after = (float(text.rstrip("fF")) for text in vals[1:])
                    hp[name] = after
                    passed = 0 < after < before and (saved is None or (ids[name] == saved[0][name] and before == saved[1][name]))
                    print(f"mcsp:{name}", ids[name], before, after, damage, "PASS" if passed else "FAIL", file=rows, sep="\t")
                    if not passed:
                        failures.append((name,before,after))
                    if not passed or name.startswith("tos_1a_"):
                        print(stage, name, damage, before, "->", after, flush=True)
            print(stage, "checked", len(hp), "failures", failures, flush=True)
            assert not failures and len(set(ids.values()))==37, failures
            send("save-all flush")
            wait("Saved the game", 40)
            send("stop")
            assert p.wait(timeout=90) == 0
            body = log.read_text("utf-8", errors="replace")
            assert "All dimensions are saved" in body
            assert not re.search("ClassCastException|NoSuchFieldError|NoSuchMethodError|Error executing task|Unexpected exception|Unexpected error|Command exception|Exception executing command|Exception ticking world|Failed to load entity|Failed to save entity", body)
            return ids, hp
        finally:
            if p.poll() is None:
                send('stop')
                try: p.wait(timeout=50)
                except subprocess.TimeoutExpired: p.terminate()

saved = run("spawn", "minecraft:explosion")
run("reload", "superbwarfare:custom_explosion", saved)
print("PASS 39 mods, all 37 MCSP variants take explosion damage, survive save and restart with matching UUID and Health, take SBW custom_explosion damage, save, shutdown")
