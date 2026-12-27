"""Release tested game jars separately from the proxy plugin and the pre-start tool."""
import argparse
import json
import hashlib
import re
import shutil
import tomllib
import zipfile
from pathlib import Path
from mod_artifacts import mod_jar, mod_version, proxy_jar, proxy_version

root = Path(__file__).resolve().parent
build = root / "build"
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--velocity4", action="store_true", help="Package the tested Velocity 4 tools separately")
parser.add_argument("--variant", default="", help="Suffix of the tested client directories, e.g. gfx")
args = parser.parse_args()
if args.variant and not re.fullmatch(r"[a-zA-Z0-9_-]+", args.variant):
    parser.error("Invalid client variant")
velocity4 = args.velocity4


def demo_dir(name):
    return build / (name + ("-" + args.variant if args.variant else ""))


target = root.parents[1] / "pack/ports"
if velocity4:
    target /= "velocity4"
target.mkdir(parents=True, exist_ok=True)
prepare_version = "1.2.0-test.1"
suffix = "1.2.0-test.7-1.21.1-neoforge"  # Bundle, each mod keeps its own declared version
demo = (demo_dir('demo-bounds') / 'test.out').read_text(encoding="utf-8", errors="replace")
hud = (demo_dir('demo-zone-live') / 'test.out').read_text(encoding="utf-8", errors="replace")
dedicated = (build / 'dedicated-bounds/suite.out').read_text(encoding="utf-8", errors="replace")
assert "SUITE DONE " in demo and "Uploaded timeline for game" in demo
assert all(f"SUITE PASS {task}" in demo for task in ("rewards", "purchase", "components", "map-codec", "shop-codec", "gui", "match"))
assert all(f"SUITE PASS {task}" in demo for task in ("map-pin-fade", "map-pin-render", "side-contract", "unified-team"))
assert all(f"SUITE PASS {task}" in dedicated for task in ("game", "shop"))
assert all(f"SUITE PASS {task}" in demo for task in ("bounds-geometry", "bounds-catalog", "bounds-teams", "bounds-codec", "safezone"))
assert "SUITE DONE bounds" in hud and all(f"SUITE PASS bounds-{task}" in hud for task in ("roster", "hud", "return", "death", "respawn"))
assert all(f"SUITE PASS bounds-{task}" in hud for task in ("watchdog", "transfer", "overlap-attack", "overlap-defense", "overlap-green"))
assert "SVO bounds legacy attack FORBIDDEN safezone=true" in dedicated
assert "SVO bounds training defense ALLOWED safezone=true" in dedicated
match = max(build.glob("match-bounds-*"), key=lambda directory: directory.stat().st_mtime)
for log in ("prepare.out", "resume.out"):
    run = (match / log).read_text(encoding="utf-8", errors="replace")
    assert "SVO bounds svo attack FORBIDDEN safezone=true [match" in run
    assert "SVO bounds svo defense ALLOWED safezone=true [match" in run
    assert "All dimensions are saved" in run
    if log == "resume.out":
        assert "Game was restored from storage" in run
    else:
        assert "Cannot prepare game: Map svo: attack spawn" in run
        assert run.count("SVO bounds ") >= 26
assert "All dimensions are saved" in dedicated
def read_log(directory, name="test.out"):
    return (directory / name).read_text(encoding="utf-8", errors="replace")


def require_pass(directory, end, tests):
    output = read_log(directory)
    assert "SUITE DONE " + end in output, directory
    for test in tests:
        assert "SUITE PASS " + test in output, (directory, test)
    return output


assert "SUITE PASS shop-live-wallet" in demo
client = require_pass(demo_dir('demo-trigger'), 'trigger', [
    'trigger-personal-zone','trigger-prepare','trigger-roster','trigger-hud','trigger-map','trigger-money','trigger-vehicles',
    'trigger-parachute','trigger-bleeding','trigger-respawn','trigger-switch','trigger-result','trigger-cleanup',
    'trigger-item-map','trigger-map-revoked',
])
assert 'Uploaded timeline for game' in client and 'reason=limit' in client
require_pass(demo_dir('demo-trigger-bases'), 'trigger-bases', [
    'trigger-base-protected','trigger-base-manual','trigger-base-forbidden','trigger-base-spectator',
    'trigger-pair','trigger-watchdog','trigger-round-reset','trigger-base-green','trigger-wallet',
    'trigger-highlight-blue','trigger-highlight-red','trigger-highlight-green',
    'trigger-preview-columns','trigger-preview-rows','trigger-preview-compact','trigger-truck','wallet-hotbar',
])
require_pass(demo_dir('demo-trigger-views'), 'trigger-views', [
    'views-prep','views-early','views-final','views-matrix','views-return','views-iron','views-dot',
    'views-acog','views-rpg','views-igla','views-javelin','views-truck','views-heli','views-abrams',
    'views-tank','views-gunner','views-idle','views-monitor','views-fpv','views-thermal','views-wallet',
    'views-wallet_scope','views-wallet_fpv','views-wallet_back',
])
require_pass(demo_dir('demo-audit-ready'), 'audit', [
    'shop-early', 'casino-early', 'audit-switch', 'audit-revive', 'audit-f5', 'audit-modern',
])
trigger = max(build.glob("match-trigger-*"), key=lambda path: path.stat().st_mtime)
start, resume = read_log(trigger, "start.out"), read_log(trigger, "resume.out")
assert 'SVO bounds trigger_training green FORBIDDEN safezone=true [match' in start
assert 'Game was restored from storage' in resume and 'reason=timeout' in resume and 'reason=cancelled' in resume
assert 'All dimensions are saved' in start and 'All dimensions are saved' in resume
lobby = read_log(trigger, "lobby.out")
assert 'SvoShop disabled on this server (serverEnabled=false)' in lobby
assert lobby.count('Unknown command or insufficient permissions') >= 4
assert 'All dimensions are saved' in lobby

def flow_with(log):
    def correct_version(folder):
        if log == 'proxy.out':
            return (folder / 'plugins/mini.jar').is_file() == velocity4
        plugin = folder / proxy.name
        return plugin.is_file() and plugin.read_bytes() == proxy.read_bytes()

    return max((d for d in build.glob('flow-trigger-*') if (d/log).is_file() and correct_version(d)),
               key=lambda d: (d/log).stat().st_mtime)


tools = build / 'velocity4' if velocity4 else build
proxy = tools / proxy_jar
prep = tools / f'svo-prepare-map-{prepare_version}.jar'
native = flow_with('proxy.out')
flow = flow_with('velocity-driver.out')
assert (flow / 'passed').read_text() == 'trigger + trigger + ctf'
driver = read_log(flow, 'velocity-driver.out')
assert 'FLOW DONE' in driver and 'FLOW PASS recovery without finish notification' in driver
assert 'FLOW PASS restore lost in-memory proxy state' in driver and 'FLOW PASS CTF return' in driver
for check in ('original team subcommands, admin split', 'three-way cycle', 'solo fighter',
              'solo live spectator', 'solo return from spectators', 'late join with squad'):
    assert f'FLOW PASS {check}' in driver, check
assert read_log(flow,'first.out').count('Subscribed to 5 Redis topics') >= 2
assert 'SVO info' in read_log(native, 'proxy.out') and 'ERROR' not in read_log(native, 'proxy.out')
assert (native / 'plugins/svo.jar').read_bytes() == proxy.read_bytes()
for tool in (proxy, prep):
    assert (flow / tool.name).read_bytes() == tool.read_bytes()
    with zipfile.ZipFile(tool) as jar:
        assert jar.testzip() is None
        assert not any(name.startswith(('dev/svocraft/test/','net/minecraft/')) for name in jar.namelist())
        if tool == proxy:
            assert json.loads(jar.read('velocity-plugin.json'))['version'] == proxy_version
        else:
            assert b'PrepareMapKt' in jar.read('META-INF/MANIFEST.MF')

expected_spawn = {mod_jar(mod).name: hashlib.sha256(mod_jar(mod).read_bytes()).hexdigest()
                  for mod in ("svocraft", "svoruntime", "svoshop", "metrics")}
assert any(json.loads(result.read_bytes()) == expected_spawn
           for result in build.glob('spawn-check-*/passed.json')), "Run test/verify-respawn.py on this exact build"
mods = []
for name in ("svocraft", "svoruntime", "svoshop", "metrics"):
    jar = mod_jar(name)
    raw = jar.read_bytes()
    assert raw == (build / "dedicated-bounds/mods" / jar.name).read_bytes()
    for folder in (match, trigger, flow):
        assert raw == (folder / "mods" / jar.name).read_bytes(), (folder, jar.name)
    for folder in ('demo-bounds', 'demo-zone-live', 'demo-audit-ready', 'demo-trigger',
                   'demo-trigger-bases', 'demo-trigger-views'):
        assert raw == (demo_dir(folder) / 'mods' / f'{name}.jar').read_bytes(), (folder, jar.name)
    with zipfile.ZipFile(jar) as content:
        assert content.testzip() is None
        mod = tomllib.loads(content.read("META-INF/neoforge.mods.toml").decode())["mods"][0]
        assert mod["modId"] == name and mod["version"] == mod_version(name)
        for path in content.namelist():
            assert not path.startswith(("dev/svocraft/test/", "config/", "saves/", "logs/"))
            if path.endswith(".class"):
                code = content.read(path)
                assert b"net/minecraftforge/" not in code, path
                assert b"probe-secret" not in code, path
    mods.append(jar)

archive = target / f"svo-game-suite-{suffix}.zip"
checksums = []
with zipfile.ZipFile(archive, "w") as bundle:
    for jar in mods:
        shutil.copyfile(jar, target / jar.name)
        data = (target / jar.name).read_bytes()
        checksums.append(f"{hashlib.sha256(data).hexdigest()}  {jar.name}")
        bundle.writestr(zipfile.ZipInfo(f"mods/{jar.name}"), data)
with zipfile.ZipFile(archive) as check:
    assert check.testzip() is None and len(check.namelist()) == 4
archive.with_suffix(".sha256").write_text("\n".join(checksums) + "\n",encoding="ascii")
for tool in (proxy, prep):
    shutil.copyfile(tool, target / tool.name)
    data = (target / tool.name).read_bytes()
    (target / tool.name).with_suffix('.sha256').write_text(f"{hashlib.sha256(data).hexdigest()}  {tool.name}\n", encoding="ascii")
    print(tool.name)
print(archive)
print(*checksums, sep="\n")
