from pathlib import Path
import subprocess as sp
import hashlib, json, shutil, time, re, struct, sys

build = Path(__file__).resolve().parents[1] / "build"
sys.path.insert(0, str(build.parent))
from mod_artifacts import mod_jar
base = build / "dedicated-bounds"
assert "server-ip=127.0.0.1" in (base / "server.properties").read_text()
assert (base / "eula.txt").read_text().strip() == "eula=true"
for mod in ("svoruntime", "svocraft", "metrics", "svoshop"):
    jar = mod_jar(mod)
    if not jar.is_file():
        raise FileNotFoundError(jar)
    # Replace only older copies of our own build products in this loopback fixture.
    for previous in (base / 'mods').glob(f"{mod}-*.jar"):
        if previous.name == jar.name:
            continue
        product = build / previous.name
        if previous.is_symlink() or not product.is_file() or previous.read_bytes() != product.read_bytes():
            raise RuntimeError(f"Unexpected mod in the test server: {previous}")
        previous.unlink()
    shutil.copyfile(jar, base / 'mods' / jar.name)
(base / "svo_game_config.json").write_text('{"enabled":true,"testMode":true}')
example = json.loads((build.parent / 'docs/mapinfo-zones.example.json').read_text('utf-8'))
def set_map(info):
    (base / 'mapinfo.json').write_text(json.dumps(info), 'utf-8')
set_map(example)
log = base / "suite.out"
with log.open('wb') as out:
    p=sp.Popen(['java','-Xms512m','-Xmx3500m','-XX:ActiveProcessorCount=4','-Dfile.encoding=UTF-8','@libraries/net/neoforged/neoforge/21.1.268/win_args.txt','nogui'],cwd=base,stdout=out,stderr=sp.STDOUT,stdin=sp.PIPE,creationflags=sp.CREATE_NO_WINDOW)
    def send(*lines):
        p.stdin.write(('\n'.join(lines)+'\n').encode());p.stdin.flush()
    def wait(pattern,timeout=20):
        end=time.monotonic()+timeout
        while time.monotonic()<end:
            content=log.read_text('utf-8',errors='replace')
            if re.search(pattern,content): return
            if p.poll() is not None:break
            time.sleep(.25)
        print(content[-1500:]);raise RuntimeError('missing '+pattern)
    print("Server PID",p.pid,flush=True)
    try:
        wait(r'Done \(.*For help',130)
        send('reload')
        wait(r'Reloaded with no KubeJS errors!',30)
        send('forceload add 0 0','gamerule doMobSpawning false','gamerule doDaylightCycle false','time set noon')
        time.sleep(2)
        send("gamerule svoMapSyncTeamMarkers true","gamerule showSvoBalanceHud true",
             "gamerule logDamageToChat false", "help balance", "help svoex",
             "setblock 0 -60 0 svocraft:flag_stand","setblock 1 -60 0 svoshop:svo_shop",
             "execute if block 0 -60 0 svocraft:flag_stand run say SUITE PASS game",
             "execute if block 1 -60 0 svoshop:svo_shop run say SUITE PASS shop",
             "setblock 0 -60 0 air","setblock 1 -60 0 air")
        wait("SUITE PASS shop")
        wait("SUITE PASS game")
        # Validate both the direct format and a legacy launcher's separate catalog.
        cases = [
            ("attack", "96 64 0", "FORBIDDEN", True), ("defense", "96 64 0", "ALLOWED", True),
            ("svo_defence", "-96 64 0", "FORBIDDEN", True), ("svo_attack", "-96 64 0", "ALLOWED", True),
            ("attack", "113 64 32", "OUTSIDE", False), ("defense", "113 64 32", "ALLOWED", False),
            ("attack", "0 64 50", "FORBIDDEN", False), ("defense", "0 64 50", "FORBIDDEN", False),
            ("defense", "128 64 0", "OUTSIDE", False),
        ]
        for side, pos, verdict, safe in cases:
            send(f"svomap bounds check {side} {pos}")
            wait(f"SVO bounds training {side} {verdict} safezone={str(safe).lower()}")
        set_map(dict(example, attack_respawn=example["defense_respawn"]))
        send('svomap bounds check attack 0 64 0')
        wait('attack spawn .*violates FORBIDDEN')
        set_map(dict(example, defense_respawn=dict(example['defense_respawn'],dimension='missing')))
        send('svomap bounds check defense 0 64 0')
        wait('defense spawn uses unknown dimension missing')
        legacy = dict(example, map_id='legacy')
        catalog = {'id':'legacy', **{k:legacy.pop(k) for k in ('team_zones','forbidden_zones')}}
        (base / "maps.json").write_text(json.dumps({'maps':[catalog]}))
        set_map(legacy)
        send('svomap bounds check attack 96 64 0')
        wait('SVO bounds legacy attack FORBIDDEN safezone=true')
        set_map(example)
        print("PASS dedicated bounds, shared exclusions, team bases, spawn validation and old startup",flush=True)
        send("svomap render tactical -500 -500 500 500 2")
        wait("Common map rendered: tactical", 300)
        maps = base / "world/svocraft/maps"
        image = (maps / "map.png").read_bytes()
        assert struct.unpack(">II", image[16:24]) == (2000,2000)
        assert hashlib.sha256(image).hexdigest() in (maps / "map.json").read_text()
        print("PASS 1000x1000 render with scale 2 and SHA-256",flush=True)
        send("save-all flush","stop")
        p.wait(timeout=120)
        assert p.returncode==0
        data=log.read_text("utf-8", errors="replace")
        for rule in ("svoMapSyncTeamMarkers","showSvoBalanceHud","logDamageToChat"):
            assert re.search(fr"Game ?rule {rule} .*",data,re.I),rule
        print("PASS dedicated server start, reload, gamerules, game/shop blocks, save, shutdown")
    finally:
        if p.poll() is None:
            send('stop')
            try: p.wait(timeout=30)
            except sp.TimeoutExpired: p.terminate()
