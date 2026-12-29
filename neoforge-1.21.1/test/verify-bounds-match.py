"""Exercise the actual CTF command router and persistence on loopback in testMode."""
from pathlib import Path
from datetime import datetime
import json
import re
import shutil
import subprocess as sp
import tempfile
import time
import sys

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root))
from mod_artifacts import mod_jar
src = root / 'build/dedicated-bounds'
assert (src / 'eula.txt').read_text().strip() == 'eula=true'
properties = (src / 'server.properties').read_text().splitlines()
assert {'server-ip=127.0.0.1','server-port=0','enable-rcon=false','enable-query=false'} <= set(properties)
work = Path(tempfile.mkdtemp(prefix="match-bounds-", dir=root / "build"))
for name in ('mods','libraries','kubejs/data'):
    shutil.copytree(src/name,work/name,ignore=shutil.ignore_patterns(
        'svocraft-*.jar','svoruntime-*.jar','metrics-*.jar','svoshop-*.jar'))
for name in ('eula.txt','server.properties','kubejs/config/web_server.json','config/voicechat/voicechat-server.properties'):
    (work/name).parent.mkdir(exist_ok=True,parents=True)
    shutil.copyfile(src/name,work/name)
for name in ("svocraft","svoruntime","metrics","svoshop"):
    shutil.copy2(mod_jar(name), work / 'mods')
config_file = work/'svo_game_config.json'
settings = dict(enabled=True, testMode=True, resultDelaySeconds=1,
                ctf=dict(timeoutSeconds=138, flagPickupSeconds=2, flagCaptureRadius=1.75, overtimeUpdateMs=25))
config_file.write_text(json.dumps(settings))
catalog = work / 'maps.json'
shutil.copyfile(root/'docs/legacy-base-zones.json',catalog)
maps = json.loads((root/'test/src/main/resources/legacy-maps.json').read_text("utf-8"))['maps']
info = work/'mapinfo.json'
saved = work/'svo_game_state.json'
def write_info(entry):
    respawns = entry['respawns']
    props = {k: entry[k] for k in ('safezones','bounds','attackRespawnZone')}
    info.write_text(json.dumps(dict(props, type="success",map_id=entry["id"],archive_path="",extract_path="world",
                                    attack_respawn=respawns['attackRespawn'],defense_respawn=respawns['defenseRespawn'])))

def run(resumed, overtime=False):
    log = work / ('overtime.out' if overtime else 'resume.out' if resumed else 'prepare.out')
    with log.open("wb") as out:
        p = sp.Popen(['java','-Xms512m','-Xmx3500m','-XX:ActiveProcessorCount=4','-Dfile.encoding=UTF-8',
                      '@libraries/net/neoforged/neoforge/21.1.268/win_args.txt','nogui'],
                     cwd=work,stdout=out,stderr=sp.STDOUT,stdin=sp.PIPE,creationflags=sp.CREATE_NO_WINDOW)
        print(work, p.pid, flush=True)
        def command(cmd):
            p.stdin.write((cmd+'\n').encode())
            p.stdin.flush()
        def expect(regex,timeout=12):
            end=time.monotonic()+timeout
            while time.monotonic()<end:
                data=log.read_text('utf-8',errors='replace')
                if re.search(regex,data): return
                if p.poll() is not None:break
                time.sleep(.15)
            print(data[-1400:])
            raise RuntimeError(regex)
        try:
            expect(r'Done \(.*For help',135)
            expect('SafezoneListener registered successfully')
            if not resumed:
                assert len(maps)==6
                for m in maps:
                    write_info(m)
                    for side, spawn in (("attack","attackRespawn"),("defense","defenseRespawn")):
                        pos=m['respawns'][spawn]
                        for test in ('attack','defense'):
                            command(f"svomap bounds check {test} {pos['x']} {pos['y']} {pos['z']}")
                            covered = not (side=='attack' and m['id']=='epstein')
                            verdict='ALLOWED' if test==side or not covered else 'FORBIDDEN'
                            expect(f"SVO bounds {m['id']} {test} {verdict} safezone={str(covered).lower()}")
                print('PASS 24 base checks across 6 legacy maps',flush=True)
                m=next(m for m in maps if m['id']=='svo')
                write_info(dict(m,respawns=dict(m['respawns'],attackRespawn=m['respawns']['defenseRespawn'])))
                command('svoctf prepare')
                expect('Cannot prepare game: Map svo: attack spawn .*violates FORBIDDEN')
                assert not saved.exists()
                write_info(m)
                command('svoctf prepare')
                expect('Transitioning to state: InGame')
                expect('Game Prepared: success=true')
                assert 'team_zones' in saved.read_text('utf-8')
                # A running game, including recovery, uses the frozen match rules.
                catalog.write_text('{"maps":[]}')
            else:
                expect('Game was restored from storage')
            if overtime:
                expect('Flag was not picked up in time. Defense wins.')
                expect('Game Finished: winner=defense')
                assert not saved.exists()
                command("stop")
                assert p.wait(timeout=55) == 0
                print('PASS restored overtime uses original flag deadline and awards defense', flush=True)
                return
            command('svomap bounds check attack 272 0 -10')
            command('svomap bounds check defense 272 0 -10')
            expect(r'SVO bounds svo attack FORBIDDEN safezone=true \[match')
            expect(r'SVO bounds svo defense ALLOWED safezone=true \[match')
            if resumed:
                command("svoctf skipprep")
                expect(r"Flag spawn succeeded")
                game = json.loads(saved.read_bytes())["match"]["game"]
                assert game['matchBootSpec']['modePayload']['rules']['flagCaptureRadius'] == 1.75
                battle = datetime.fromisoformat(game['expectedEnd']) - datetime.fromisoformat(game['expectedPreparationsEnd'])
                assert battle.total_seconds() == 138, battle
                print('PASS CTF skipprep uses frozen configured duration', flush=True)
            command('stop')
            p.wait(timeout=55)
            assert p.returncode==0
            print('PASS CTF restart and recovery' if resumed else 'PASS CTF rejection, preparation and frozen rules',flush=True)
        finally:
            if p.poll() is None:
                command('stop')
                try: p.wait(timeout=45)
                except sp.TimeoutExpired: p.terminate()
run(False)
# Emulate a stand placed by a defender in the persisted snapshot, without a graphics client.
snapshot = json.loads(saved.read_bytes())
match = snapshot["match"]
match["payload"] = dict(defenseFlagStand=dict(dimension="minecraft:overworld",x=0,y=70,z=0))
assert match["game"]["matchBootSpec"]["modePayload"]["rules"]["flagPickupSeconds"] == 2
saved.write_text(json.dumps(snapshot))
settings["ctf"] = dict(timeoutSeconds=45, flagPickupSeconds=3600, flagCaptureRadius=6.0)
config_file.write_text(json.dumps(settings))
run(True)
snapshot = json.loads(saved.read_bytes())
match = snapshot["match"]
assert match["payload"]["phase"] == "Game"
dropped = match["game"]["expectedPreparationsEnd"]
match["payload"].update(phase="Overtime", overtimeStartTime=dropped, flagDroppedTime=dropped)
saved.write_text(json.dumps(snapshot))
# Publish real metadata from an optional read-only catalog copy. No world archives are needed.
if '--catalog' in sys.argv:
    data = json.loads(Path(sys.argv[sys.argv.index('--catalog') + 1]).read_bytes())
    catalog.write_text(json.dumps(data))
    example = json.loads((root/'docs/matches/svo_game_config.json').read_bytes())
    example.update(enabled=True, testMode=True, resultDelaySeconds=1)
    example['ctf']['flagPickupSeconds'] = 3600
    config_file.write_text(json.dumps(example))
run(True, overtime=True)
if '--catalog' in sys.argv:
    published = json.loads((work/'svo_event_server_capabilities.json').read_bytes())
    available = {m['id']: m for m in published['maps']}
    for row in data['maps']:
        ids = sorted(m['id'] for m in data['maps'] if m['archivePath'] == row['archivePath'])
        assert available[row['id']]['sharedIds'] == ids
    for preset in (root/'docs/matches/presets').glob('*.json'):
        value = json.loads(preset.read_bytes())
        assert value['teams'] in available[value['map']]['modes'][value['mode']], preset
    print('PASS example maps, side counts and shared ZIP references', flush=True)
