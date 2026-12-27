"""Verify the first post-death packet on a real NeoForge client and a loopback-only test server."""
from contextlib import suppress
from pathlib import Path
import argparse
import hashlib
import json
import re
import shutil
import socket
import subprocess as sp
import sys
import tempfile
import time
import tomllib
from zipfile import ZipFile

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root))
from mod_artifacts import mod_jar, modules

build = root / 'build'
fixture = build / 'dedicated-bounds'
work = Path(tempfile.mkdtemp(prefix='spawn-check-', dir=build))
client, server = work / 'client', work / 'server'
print('Test world', work, flush=True)
flags = getattr(sp, 'CREATE_NO_WINDOW', 0)
with socket.socket() as sock:
    sock.bind(('127.0.0.1', 0))
    port = sock.getsockname()[1]
address = f'127.0.0.1:{port}'
player = 'SvoPackDemo'
processes = {}
revive = root / 'test/fixtures/revive'
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--trace', action='store_true', help='Print packets without producing a release check')
parser.add_argument('--ulyupinsk', type=Path, help='Use mapinfo.json and maps/svo_void.zip from this directory')
parser.add_argument('--client-mods', type=Path, help='Use the released client JAR set, excluding voice capture')
options = parser.parse_args()
diagnostic = options.trace
uly = options.ulyupinsk
origin = (24, 4, -278) if uly else (0, -60, 40)


def hashes(directory):
    return {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in (directory / 'mods').glob('*.jar')
            if any(p.name.startswith(mod + '-') for mod in modules)}


def prepare():
    assert (fixture / 'eula.txt').read_text().strip() == 'eula=true'
    props = (fixture / 'server.properties').read_text().splitlines()
    assert {'server-ip=127.0.0.1', 'server-port=0', 'enable-rcon=false', 'enable-query=false'} <= set(props)
    for folder in (server, client):
        folder.mkdir()
        source = options.client_mods if folder == client and options.client_mods else fixture / 'mods'
        shutil.copytree(source, folder / 'mods', ignore=shutil.ignore_patterns(
            *(f'{mod}-*.jar' for mod in modules), 'svovoice-*', 'voicechat-*', 'svcmuteaddon-*'))
        for mod in modules:
            shutil.copy2(mod_jar(mod), folder / 'mods')
        if folder == server or not options.client_mods:
            assert not list((folder / 'mods').glob('svoentry*.jar'))
        else:
            assert len(list((folder / 'mods').glob('svoentry*.jar'))) == 1
        shutil.copytree(fixture / 'kubejs/data', folder / 'kubejs/data')
        (folder / 'kubejs/config').mkdir()
        shutil.copyfile(fixture / 'kubejs/config/web_server.json', folder / 'kubejs/config/web_server.json')
    shutil.copyfile(fixture / 'eula.txt', server / 'eula.txt')
    (server / 'config').mkdir()
    (client / 'config').mkdir()
    settings = json.loads((revive / 'playerrevive.json').read_bytes())
    assert settings['bleeding']['bleedTime'] == 400 and settings['revive']['requiredReviveProgress'] == 200
    compat = tomllib.loads((revive / 'playerrevive_compat-server.toml').read_text('utf-8'))
    assert compat['general']['killDownedPlayerWithoutOnlineTeammates'] is False
    for file in ('playerrevive.json', 'playerrevive_compat-server.toml'):
        shutil.copyfile(revive / file, server / 'config' / file)
    shutil.copyfile(revive / 'playerrevive-client.json', client / 'config/playerrevive-client.json')
    shutil.copytree(fixture / 'libraries', server / 'libraries')
    # No external listeners or credentials. Demo client joins this disposable instance only.
    props = [s for s in props if not s.startswith(('server-port=', 'online-mode=', 'max-players=', 'gamemode='))]
    props += [f'server-port={port}', 'online-mode=false', 'max-players=1', 'gamemode=survival']
    (server / 'server.properties').write_text('\n'.join(props) + '\n')
    cfg = json.loads((root / 'docs/trigger-server.example.json').read_bytes())
    (server / 'svo_game_config.json').write_text(json.dumps(cfg))
    if uly:
        info = json.loads((uly / 'mapinfo.json').read_bytes())
        assert info['map_id'] == 'svo_void' and 'level-name=world' in props
        with ZipFile(uly / 'maps/svo_void.zip') as archive:
            assert 'level.dat' in archive.namelist()
            for file in archive.namelist():
                if file == 'level.dat' or re.fullmatch(r'(entities|region|poi)/r[.]-?\d+[.]-?\d+[.]mca', file):
                    archive.extract(file, server / 'world')
    else:
        info = json.loads((root / 'docs/mapinfo-trigger.example.json').read_bytes())
        for spawn in [*info['trigger']['spawns'].values(), info['attack_respawn'], info['defense_respawn']]:
            spawn['y'] = -60
    (server / 'mapinfo.json').write_text(json.dumps(info))
    (server / 'maps.json').write_text('{"maps":[]}')
    args = (build / 'game.args').read_text('utf-8').splitlines()
    cp = args[args.index('"-cp"') + 1]
    source = root / 'test/respawn/RespawnProbe.java'
    (work / 'compile.args').write_text(f'-proc:none -encoding UTF-8 --release 21 -cp {cp} -d classes "{source.as_posix()}"', 'utf-8')
    sp.run(['javac', '@compile.args'], cwd=work, creationflags=flags, check=True)
    with ZipFile(client / 'mods/spawn-probe.jar', 'w') as archive:
        archive.writestr('META-INF/neoforge.mods.toml', 'modLoader="javafml"\nloaderVersion="[4,)"\n'
                         'license="All Rights Reserved"\n[[mods]]\nmodId="svospawnprobe"\nversion="1"\n')
        for f in (work / 'classes').rglob('*.class'):
            archive.write(f, f.relative_to(work / 'classes'))
    args = (build / 'demo-bounds/launch.args').read_text('utf-8').splitlines()
    assert '"--demo"' in args and args[args.index('"--accessToken"') + 1] == '"0"'
    assert args[args.index('"--username"') + 1] == f'"{player}"'
    args[args.index('"--gameDir"') + 1] = f'"{client.as_posix()}"'
    args = [s for s in args if 'svo.suite.test' not in s and 'preferIPv6Addresses' not in s]
    args[:0] = ['"-Dsvo.respawn.probe=true"', f'"-Dsvo.respawn.address={address}"', '"-Djava.net.preferIPv4Stack=true"']
    if not options.client_mods:
        args += ['"--quickPlayMultiplayer"', f'"{address}"']
    (client / 'launch.args').write_text('\n'.join(args), 'utf-8')
    (client / 'options.txt').write_text(
        'version:3955\nlang:en_us\nguiScale:2\nonboardAccessibility:false\ntutorialStep:none\n'
        'joinedFirstServer:true\npauseOnLostFocus:false\nsoundCategory_master:0.0\nmaxFps:45\n'
        'renderDistance:4\nenableVsync:false\n', 'ascii')


def run(folder, *args):
    with (folder / 'test.out').open('wb') as log:
        processes[folder] = sp.Popen(['java', *args], cwd=folder, stdin=sp.PIPE, stdout=log,
                                     stderr=sp.STDOUT, creationflags=flags)


def output(folder):
    return (folder / 'test.out').read_text('utf-8', errors='replace')


def expect(folder, pattern, start=0, timeout=20):
    end = time.monotonic() + timeout
    while time.monotonic() < end and processes[folder].poll() is None:
        data = output(folder)[start:]
        if re.search(pattern, data):
            return
        if "Couldn't connect to server" in data or "SPAWN_TRACE FAIL" in data:
            break
        time.sleep(.1)
    raise RuntimeError(f'{folder}/test.out missing {pattern}\n' + output(folder)[-850:])


def cmd(*lines):
    stream = processes[server].stdin
    stream.write(('\n'.join(lines) + '\n').encode())
    stream.flush()


def respawn(label, expected, *commands, tps=20, while_downed=None, death_site=origin):
    a, b, c = death_site
    cmd(*commands, f'tp {player} {a + .5} {b} {c + .5}')
    time.sleep(20 / tps)
    start = len(output(client))
    server_start = len(output(server))
    killed = time.monotonic()
    cmd('kill ' + player)
    if while_downed:
        expect(client, 'is bleeding out', start)
        cmd(while_downed)
    expect(client, 'SPAWN_TRACE RESET minecraft:overworld', start, 400 / tps + 22)
    elapsed = time.monotonic() - killed
    expect(client, 'SPAWN_TRACE POS ', start)
    time.sleep(1.0)
    trace = output(client)[start:]
    trace = trace[trace.index('SPAWN_TRACE RESET'):]
    coords = [tuple(map(float, s.split())) for s in re.findall(r'SPAWN_TRACE POS ([0-9.E+ -]+)', trace)]
    print(label, '->', coords, f'after {elapsed:.1f}s', flush=True)
    if not diagnostic:
        assert elapsed >= 395 / tps, (label, 'premature death', elapsed)
        assert trace.count('SPAWN_TRACE RESET') == 1, label
        assert coords and coords[0] == expected, (label, coords, expected)
        # The map uses the center of the spawn block. Gravity can settle the player by
        # half a block while terrain loads. Never accept a second horizontal destination.
        x, y, z = expected
        assert all(px == x and pz == z and y - .5 <= py <= y for px, py, pz in coords), (label, coords)
        assert 'moved too quickly!' not in output(server)[server_start:], label


def verify():
    run(server, '-Xms512m', '-Xmx3200m', '-XX:ActiveProcessorCount=4', '-Dfile.encoding=UTF-8',
        '-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8', '-Djava.net.preferIPv4Stack=true',
        '@libraries/net/neoforged/neoforge/21.1.268/win_args.txt', 'nogui')
    expect(server, 'For help, type', timeout=150)
    assert address in output(server)
    cmd('gamerule doImmediateRespawn true', 'gamerule doMobSpawning false', 'gamerule spawnRadius 0')
    if uly:
        cmd('setworldspawn 17 21 -285')
    else:
        cmd('setworldspawn 17 -60 23')
    # Sodium's Windows NVIDIA workaround needs enough command-line space for its marker.
    run(client, '@' + str(client / 'launch.args'))
    expect(client, 'SPAWN_TRACE READY', timeout=150)
    expect(server, player + ' joined the game')
    if options.client_mods:
        assert 'Cannot send clientbound payloads on the client' not in output(client)
        assert '/ERROR] [Sodium-NvidiaWorkarounds/' not in output(client)
    if uly:
        blue, red = (272.5, .5, -9.5), (-193.5, -2.5, -570.5)
        cmd('svotrigger start 2')
        expect(server, 'Trigger .*svo_void.*2')
        respawn('Ulyupinsk blue', blue)
        cmd('svotrigger skipprep')
        respawn('Ulyupinsk to red while wounded', red, while_downed=f'svotrigger switch {player} red')
        cmd('svotrigger stop')
        expect(server, 'State cleared', timeout=35)
        cmd('svoctf prepare')
        expect(server, 'Game Prepared: success=true')
        respawn('Ulyupinsk CTF defense', blue)
        respawn('Ulyupinsk CTF attack', red, 'team join svo_attack ' + player)
        print('TRACE complete' if diagnostic else 'PASS Ulyupinsk Trigger and CTF')
        return
    blue, red, green = (-309.5, -59.5, .5), (310.5, -59.5, .5), (.5, -59.5, 310.5)
    cmd('svotrigger start 3')
    expect(server, 'Trigger .*trigger_training.*3')
    respawn('Trigger blue, preparation', blue)
    cmd('svotrigger skipprep', 'svotrigger status')
    expect(server, 'Game .*green 0/600')
    respawn('Trigger red after switch', red, f'svotrigger switch {player} red')
    cmd('tick rate 5')
    expect(server, 'Set the target tick rate to 5[.,]0')
    respawn('Trigger green at 5 TPS', green, f'svotrigger switch {player} green', tps=5)
    cmd('tick rate 20')
    expect(server, 'Set the target tick rate to 20[.,]0')
    respawn('Trigger back from spectator', blue, f'svotrigger switch {player} spectators',
            f'svotrigger switch {player} blue')
    respawn('Trigger overrides personal spawn', blue, f'spawnpoint {player} 32 -60 32')
    cmd('svotrigger stop')
    expect(server, 'State cleared', timeout=35)
    if 'SPAWN_TRACE RESET' not in output(client):
        raise AssertionError('No client respawns')
    # Outside a match the personal spawn must remain intact.
    # Forced personal spawn adds vanilla's 0.1 to Y, the team's 0.5 applies only in a match.
    # Keep the no-match control near its own spawn. Over long distances vanilla can
    # report "moved too quickly" independently of SVO. Match cases span 300+ blocks.
    respawn('No match, personal spawn', (32.5, -59.9, 32.5), death_site=(30, -60, 36))
    cmd('svoctf prepare')
    expect(server, 'Game Prepared: success=true')
    respawn('CTF defense', blue)
    respawn('CTF attack', red, 'team join svo_attack ' + player)
    if not diagnostic:
        assert hashes(server) == hashes(client) and len(hashes(server)) == len(modules)
        (work / 'passed.json').write_text(json.dumps(hashes(server), sort_keys=True))
    print('TRACE complete' if diagnostic else 'PASS team base in first packet and no horizontal correction')


if __name__ == '__main__':
    prepare()
    try:
        verify()
    finally:
        if client in processes:
            (client / 'finish').touch()
            with suppress(sp.TimeoutExpired):
                processes[client].wait(12)
        if server in processes and processes[server].poll() is None:
            with suppress(OSError, sp.TimeoutExpired):
                cmd('stop')
                processes[server].wait(30)
        for process in processes.values():
            if process.poll() is None:
                process.terminate()
                process.wait(15)
