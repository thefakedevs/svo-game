"""Run local trigger lifecycle checks against isolated copies of the packaged NeoForge server."""
from pathlib import Path
import copy
import json
import re
import shutil
import subprocess as sp
import tempfile
import sys
import time

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root))
from mod_artifacts import mod_jar
src = root / 'build/dedicated-bounds'
assert (src / 'eula.txt').read_text().strip() == 'eula=true'
properties = (src / 'server.properties').read_text().splitlines()
assert {'server-ip=127.0.0.1', 'server-port=0', 'enable-rcon=false', 'enable-query=false'} <= set(properties)
work = Path(tempfile.mkdtemp(prefix="match-trigger-", dir=root / "build"))
for name in ('mods', 'libraries', 'kubejs/data'):
    shutil.copytree(src/name, work/name, ignore=shutil.ignore_patterns(
        "svocraft-*.jar", "svoruntime-*.jar", "metrics-*.jar", "svoshop-*.jar"))
for name in ('eula.txt','server.properties','kubejs/config/web_server.json','config/voicechat/voicechat-server.properties'):
    (work/name).parent.mkdir(exist_ok=True, parents=True)
    shutil.copyfile(src/name, work/name)
for name in ("svocraft","svoruntime","metrics","svoshop"):
    jar = mod_jar(name)
    shutil.copy2(jar, work/'mods'/jar.name)
info = json.loads((root/'docs/mapinfo-trigger.example.json').read_text('utf-8'))
settings = json.loads((root/'docs/trigger-server.example.json').read_text('utf-8'))
pause_seconds = info['trigger']['pauseSeconds']
travel_seconds = info['trigger']['travelSeconds']
assert (pause_seconds, travel_seconds) == (300, 120)
live_catalog = json.loads((root/'docs/maps-live.example.json').read_text('utf-8'))
assert {m['id']: (m['trigger']['pauseSeconds'], m['trigger']['travelSeconds'])
        for m in live_catalog['maps'] if m.get('trigger')} == {
    'svo_void': (pause_seconds, travel_seconds), 'trigger_training': (pause_seconds, travel_seconds),
}
pause_ticks, travel_ticks = 20 * pause_seconds, 20 * travel_seconds
settings['trigger'].update(timeoutSeconds=pause_seconds + 20, preparationSeconds=100)
(work/'svo_game_config.json').write_text(json.dumps(settings))
saved = work/'svo_game_state.json'
catalog = work/'maps.json'
mapfile = work/'mapinfo.json'
bad = copy.deepcopy(info)
del bad['trigger']['spawns']['green']
mapfile.write_text(json.dumps(bad))
print(work, flush=True)

def run(resumed, *, lobby=False):
    log = work / ('lobby.out' if lobby else 'resume.out' if resumed else 'start.out')
    with log.open('wb') as out:
        p = sp.Popen(['java','-Xms512m','-Xmx3500m','-XX:ActiveProcessorCount=4','-Dfile.encoding=UTF-8',
                      '@libraries/net/neoforged/neoforge/21.1.268/win_args.txt','nogui'],
                     cwd=work,stdout=out,stderr=sp.STDOUT,stdin=sp.PIPE,creationflags=sp.CREATE_NO_WINDOW)
        pos = 0

        def command(cmd):
            p.stdin.write((cmd+'\n').encode())
            p.stdin.flush()

        def expect(regex, timeout=15):
            nonlocal pos
            end = time.monotonic()+timeout
            while time.monotonic() < end:
                raw = log.read_bytes()
                try:
                    data = raw.decode('utf-8')
                except UnicodeDecodeError:
                    data = raw.decode('cp1251', errors='replace')
                match = re.search(regex,data[pos:])
                if match:
                    pos += match.end()
                    return match
                if p.poll() is not None:
                    break
                time.sleep(.15)
            print(ascii(data[-1800:]))
            raise RuntimeError(regex)

        try:
            if lobby:
                expect(r'SvoShop disabled on this server \(serverEnabled=false\)', 180)
                expect(r'Done \(.*For help', 180)
                # The gamerule alone must never re-enable a disabled economy.
                for visibility in ('false', 'true'):
                    command('gamerule showSvoBalanceHud ' + visibility)
                    expect(r'Game ?rule showSvoBalanceHud .*' + visibility)
                    for name in ('balance', 'svoshop'):
                        command('help ' + name)
                        expect('Unknown command or insufficient permissions')
                command('stop')
                p.wait(timeout=70)
                assert p.returncode == 0
                assert b'SvoShop started' not in log.read_bytes()
                return
            expect(r'Done \(.*For help', 180)
            expect('Capabilities published: modes=')
            capabilities = json.loads((work/'svo_event_server_capabilities.json').read_text('utf-8'))
            modes = {m['id']: m for m in capabilities['installedModes']}
            assert set(modes) >= {'trigger','ctf','extraction'}
            ctf = {r['id']: r for r in modes['ctf']['rules']}
            supply = ctf['flagStandSupply']
            assert supply['type']=='ENUM' and supply['default']=='PUBLIC'
            assert [o['id'] for o in supply['options']] == ['PUBLIC','ALWAYS','MANUAL']
            assert all('default' in r for mode in ('ctf','trigger') for r in modes[mode]['rules'])
            if not resumed:
                command('help svoshop')
                expect('/svoshop reload')
                command('help balance')
                expect('/balance')
                command('svotrigger start 3')
                expect(r'Нет спауна green')
                assert not saved.exists()
                # Legacy startup may omit the custom map fields even when it kept team_zones.
                catalog.write_text(json.dumps({'maps':[{'id':info['map_id'],'trigger':info['trigger']}]}))
                mapfile.write_text(json.dumps({k:v for k,v in info.items() if k != 'trigger'}))
                command('svotrigger start 3')
                expect('Trigger .*trigger_training.*3')
                command('svotrigger status')
                expect(r'Preparation .*green 0/600')
                command('svotrigger demo 2')
                expect('Матч уже идёт')
                command('svomap bounds check green 310 64 0')
                expect(r'SVO bounds trigger_training green FORBIDDEN safezone=true \[match')
                command('svotrigger skipprep')
                expect('Подготовка пропущена')
                # Verify a real checkpoint during the production five-minute centre pause,
                # then stop after movement starts to test in-flight recovery.
                deadline = time.monotonic() + pause_seconds + 75
                while True:
                    try:
                        state = json.loads(saved.read_text('utf-8'))['match']['payload']
                    except (FileNotFoundError, json.JSONDecodeError):
                        if time.monotonic() >= deadline:
                            raise
                        time.sleep(.25)
                        continue
                    if state['ticks'] > 0:
                        break
                    if time.monotonic() >= deadline:
                        raise TimeoutError('No initial Trigger checkpoint')
                    time.sleep(.25)
                position = state['position']
                assert 0 < state['ticks'] <= pause_ticks
                assert (position['x'], position['z']) == (info['trigger']['centerX'], info['trigger']['centerZ'])
                assert position['waitTicks'] == pause_ticks - state['ticks'] and position['travelTicksLeft'] == 0
                print("PASS centre pause checkpoint", state['ticks'], position['waitTicks'], flush=True)
                while True:
                    command('svotrigger status')
                    remaining = int(expect(r'Game . (\d+) .*green 0/600')[1])
                    if remaining <= 17:
                        break
                    if time.monotonic() >= deadline:
                        raise TimeoutError('Trigger still in initial pause')
                    time.sleep(min(5, remaining - 17))
            else:
                command('svotrigger status')
                expect(r'Game .*green 0/600')
                expect(r'\[trigger\] finished MatchResult\(winnerId=null, scores=\{blue=0, red=0, green=0\}, reason=timeout', 30)
                expect('State cleared')
                assert not saved.exists()
                command('svotrigger demo 2')
                expect('Trigger .*trigger_demo.*2')
                command('svotrigger status')
                expect(r'Preparation .*blue 0/600.*red 0/600')
                command('svotrigger stop')
                expect(r'reason=cancelled')
                expect('State cleared')
                assert not saved.exists()
                command('svotrigger status')
                expect('Нет матча trigger')
            command('stop')
            p.wait(timeout=70)
            assert p.returncode==0
        finally:
            if p.poll() is None:
                command('stop')
                try:
                    p.wait(timeout=45)
                except sp.TimeoutExpired:
                    p.terminate()

run(False)
checkpoint = json.loads(saved.read_text('utf-8'))['match']
round_state = checkpoint['payload']
assert round_state['preparationLeft'] == 0 and pause_ticks < round_state['ticks'] < pause_ticks + 400, round_state
position = round_state['position']
assert position['waitTicks'] == 0 and position['travelTicksLeft'] == pause_ticks + travel_ticks - round_state['ticks']
for axis in ('X', 'Z'):
    centre = info['trigger']['center' + axis]
    target = position['target' + axis]
    expected = centre + (target - centre) * (round_state['ticks'] - pause_ticks) / travel_ticks
    assert abs(position[axis.lower()] - expected) < 1e-8, position
assert checkpoint['game']['modeId'] == 'trigger'
print("PASS validation, 3 sides, preparation, bounds, moving objective, shutdown checkpoint", flush=True)
mapfile.write_text(json.dumps(bad))
catalog.write_text('{"maps":[]}')
run(True)
events = [[json.loads(s) for s in path.read_text('utf-8').splitlines()] for path in
          (work/'svogame_metrics').glob('*/timeline.ndjson') if path.parent.name != 'nogame']
assert len(events)==2
assert sorted(t[-1]['reason'] for t in events) == ['cancelled','timeout']
assert all([e['type'] for e in t] == ['game_started','game_ended'] for t in events)
assert all(t[0]['modeId'] == 'trigger' and t[-1]['winningTeam'] is None for t in events)
print("PASS restored game, timeout draw, 2 sides, cancel, clean next game", flush=True)

# Reuse the same isolated mod set and generated common config for the lobby role.
settings.update(enabled=False, testMode=False, singleplayerDevelopment=False)
(work/'svo_game_config.json').write_text(json.dumps(settings))
shop = work/'config/svoshop-common.toml'
toml = shop.read_text('utf-8')
assert toml.count('serverEnabled = true') == 1
shop.write_text(toml.replace('serverEnabled = true', 'serverEnabled = false'), 'utf-8')
run(False, lobby=True)
print("PASS game shop enabled, lobby economy disabled with both HUD gamerule values", flush=True)
