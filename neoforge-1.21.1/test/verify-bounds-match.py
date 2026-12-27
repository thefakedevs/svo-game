"""Exercise the actual CTF command router and persistence on loopback in testMode."""
from pathlib import Path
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
(work/'svo_game_config.json').write_text('{"enabled":true,"testMode":true}')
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

def run(resumed):
    log = work / ('resume.out' if resumed else 'prepare.out')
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
            command('svomap bounds check attack 272 0 -10')
            command('svomap bounds check defense 272 0 -10')
            expect(r'SVO bounds svo attack FORBIDDEN safezone=true \[match')
            expect(r'SVO bounds svo defense ALLOWED safezone=true \[match')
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
run(True)
