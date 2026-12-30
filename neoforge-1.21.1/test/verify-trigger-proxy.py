"""Isolated Velocity command -> Redis -> NeoForge -> Redis acceptance test.
Pass --training DIR to run the real --serve launcher with deploy/training.py output.
Add --duo-map ID for a second map in the same catalog, used for two sides and CTF.
Add --voice JAR to check the match-side SvoVoice add-on and native SVC startup.
Add --voice-probe DIR with PlayerRevive configs for the dedicated packet and revive timing tests only.
No live accounts, server endpoints, tokens or production configs are used.
--redis-recovery exercises silent sockets and a refused SET before the usual full match cycle.
Use --idle-seconds N to leave the empty game online before launching consecutive matches.
Combine --smoke and --redis-recovery to test the real Velocity subscription separately.
Use --smoke --examples FILE with capabilities from verify-bounds-match.py --catalog FILE.
"""
import contextlib
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess as sp
import tempfile
import sys
import threading
import time
import uuid
from zipfile import ZipFile

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root))
from mod_artifacts import prepare_jar, mod_jar, proxy_jar, proxy_version
build = root/'build'
src = build/'dedicated-bounds'
suite = ('svocraft','svoruntime','metrics','svoshop')
work = Path(tempfile.mkdtemp(prefix='flow-trigger-', dir=build))
print(work, flush=True)
java = ['java','-XX:ActiveProcessorCount=4','-Dfile.encoding=UTF-8']
velocity4 = '--velocity4' in sys.argv
extended = '--extended' in sys.argv
voice = Path(sys.argv[sys.argv.index('--voice') + 1]).resolve(strict=True) if '--voice' in sys.argv else None
voice_probe = Path(sys.argv[sys.argv.index('--voice-probe') + 1]).resolve(strict=True) if '--voice-probe' in sys.argv else None
if voice_probe:
    assert voice is not None and '--training' not in sys.argv
    java.append('-Dsvovoice.probe=true')
training = Path(sys.argv[sys.argv.index('--training') + 1]).resolve() if '--training' in sys.argv else None
duo = sys.argv[sys.argv.index('--duo-map') + 1] if '--duo-map' in sys.argv else 'trigger_training'
if not re.fullmatch(r'[a-z0-9_]+', duo) or (not training and duo != 'trigger_training'):
    raise ValueError('Provide a valid --duo-map ID with --training <catalog directory>')
proxy_build = build/'velocity4' if velocity4 else build
proxy_deps = build/'deps'/('velocity4' if velocity4 else 'velocity')
proxy_java = [os.getenv('SVO_PROXY_JAVA', java[0]), *java[1:]]
processes = []
game_topics = 8  # Includes the match-scoped squad voice directory.


def unused_port():
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        return sock.getsockname()[1]


def start(name, cmd, directory=work):
    log = directory/(name+'.out')
    with log.open('wb') as out:
        proc = sp.Popen(cmd, cwd=directory, stdin=sp.PIPE, stdout=out, stderr=sp.STDOUT,
                        creationflags=getattr(sp, 'CREATE_NO_WINDOW', 0))
    processes.append((name,proc,log))
    return proc,log


def wait_for(proc,log,text,seconds=140):
    until = time.monotonic()+seconds
    while time.monotonic()<until:
        if text in log.read_bytes().decode('utf-8','replace'):
            return
        if proc.poll() is not None:
            break
        time.sleep(.15)
    raise RuntimeError(f'{log} missing {text}')


def command(port, *args):
    with socket.create_connection(('127.0.0.1',port),timeout=2) as sock:
        payload = f'*{len(args)}\r\n' + ''.join(f'${len(arg.encode())}\r\n{arg}\r\n' for arg in args)
        sock.sendall(payload.encode())
        return sock.recv(16384)


class Squads(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        pass

    def do_POST(self):
        assert self.headers.get('Authorization') == 'Bearer test-local'
        assert self.path == '/api/service/squads/by-users'
        users = json.loads(self.rfile.read(int(self.headers['content-length'])))['userIds']
        response = []
        fixture = work/'velocity'/'voice-site.txt'
        scenario = fixture.read_text() if voice and fixture.exists() else ''
        if scenario == 'down':
            self.send_error(503, 'local voice test')
            return
        groups = ((1,2,10),(3,4))
        if scenario == 'move':
            groups = ((1,10),(3,4,2))
        if scenario == 'empty':
            groups = ()
        for members in groups:
            ids = [str(uuid.UUID(int=i)) for i in members]
            matched = [{'id': key,'username': 'Pilot'+str(uuid.UUID(key).int)} for key in ids if key in users]
            if matched:
                response.append({'squad':{'id':str(uuid.UUID(int=members[0]+300)), 'name':'S'+str(members[0]),
                                'leaderUserId':ids[0],'memberCount':len(members),'maxMembers':5}, 'matchedUsers':matched})
        data = json.dumps(response).encode()
        self.send_response(200)
        self.send_header('Content-type','application/json')
        self.send_header('Content-length',str(len(data)))
        self.end_headers()
        self.wfile.write(data)


def setup(port,api):
    assert (src/'eula.txt').read_text().strip() == 'eula=true'
    props = (src/'server.properties').read_text().splitlines()
    assert {'server-ip=127.0.0.1','server-port=0','enable-rcon=false','enable-query=false'} <= set(props)
    for name in ('mods','libraries','kubejs/data'):
        shutil.copytree(src/name,work/name,ignore=shutil.ignore_patterns('svcmuteaddon-*.jar', *(f'{mod}-*.jar' for mod in suite)))
    for name in ('eula.txt','server.properties','kubejs/config/web_server.json','config/voicechat/voicechat-server.properties'):
        (work/name).parent.mkdir(exist_ok=True,parents=True)
        shutil.copyfile(src/name,work/name)
    for name in suite:
        shutil.copy2(mod_jar(name),work/'mods')
    if voice:
        assert voice.name.startswith('svovoice-') and voice.suffix == '.jar'
        shutil.copy2(voice, work/'mods')
        svc = work/'config/voicechat/voicechat-server.properties'
        config, count = re.subn(r'(?m)^enable_groups=(true|false)$', 'enable_groups=false', svc.read_text())
        assert count == 1 and 'bind_address=127.0.0.1' in config and 'port=0' in config
        svc.write_text(config)
        if voice_probe:
            shutil.copy2(voice.parent/'voice-probe.jar', work/'mods')
            for name in ('playerrevive.json','playerrevive_compat-server.toml'):
                shutil.copyfile(voice_probe/name, work/'config'/name)
            for field in ('max_voice_distance', 'whisper_distance'):
                expected = next(l for l in (voice_probe/'voicechat-server.properties').read_text().splitlines() if l.startswith(field+'='))
                config, count = re.subn(r'(?m)^'+field+r'=.+$', expected, config)
                assert count == 1
            svc.write_text(config)
    settings = json.loads((root/'docs/trigger-server.example.json').read_text('utf-8'))
    settings.update(testMode=False,singleplayerDevelopment=False,resultDelaySeconds=2, redisUrl=f'redis://127.0.0.1:{port}')
    settings['trigger'].update(preparationSeconds=2,timeoutSeconds=210)
    if training:
        settings['availableMaps'] = []  # Read the same catalog as the live event server.
    (work/'svo_game_config.json').write_text(json.dumps(settings))
    config = dict(autogenerated=False,redisUrl=settings['redisUrl'],backendToken='test-local',
                  backendBaseUrl=f'http://127.0.0.1:{api}',lobbyServerName='lobby',gameServerName='game',
                  voting=dict(presets=['trio','flag'],durationSeconds=30),recovery=dict(syncIntervalSeconds=1),
                  tuning=dict(clockIntervalMs=100,draftSeconds=2,transferDelayMs=150,squadRefreshSeconds=1))
    (work/'presets').mkdir()
    for name,preset in {
        'trio': dict(name='Training',map='trigger_training',mode='trigger',teams=3),
        'flag': dict(name='Flag',map=duo,mode='ctf',teams=2,rules=dict(flagPickupSeconds=13)),
        'manual': dict(name='Solo',map=duo,mode='trigger',teams=2),
    }.items():
        (work/'presets'/f'{name}.json').write_text(json.dumps(preset))
    if extended:
        assert not training
        config.update(publicGames=dict(minReadyPlayers=6),voting=dict(presets=['trio','flag'],durationSeconds=3))
        options = (work/'libraries/net/neoforged/neoforge/21.1.268/win_args.txt').read_text('utf-8')
        (work/'neoforge_args.txt').write_text('-Xms512m\n-Xmx3500m\n-XX:ActiveProcessorCount=4\n-Dfile.encoding=UTF-8\n'+options, 'utf-8')
    (work/'svo-velocity-config.json').write_text(json.dumps(config))
    if training:
        catalog = json.loads((training/'maps.json').read_text('utf-8'))
        (work/'maps').mkdir()
        shutil.copyfile(training/'maps.json', work/'maps.json')
        for map_id in {'trigger_training', duo}:
            item, = (m for m in catalog['maps'] if m['id'] == map_id)
            assert item['extractPath'] == 'svo_game'
            path = f'maps/{map_id}.zip'
            assert item['archivePath'] == path
            shutil.copyfile(training/path, work/path)
        assert 'level-name=world' in props
        props[props.index('level-name=world')] = 'level-name=svo_game'
        (work/'server.properties').write_text('\n'.join(props)+'\n')
        (work/'svo_game').mkdir()
        (work/'svo_game/.svo-disposable').write_text('svo_game')
        args = (work/'libraries/net/neoforged/neoforge/21.1.268/win_args.txt').read_text('utf-8')
        (work/'neoforge_args.txt').write_text('-Xms512m\n-Xmx4G\n-XX:ActiveProcessorCount=4\n-Dfile.encoding=UTF-8\n'+args, 'utf-8')
        return
    info = json.loads((root/'docs/mapinfo-trigger.example.json').read_text('utf-8'))
    catalog = dict(id=info['map_id'], archivePath=info['archive_path'], extractPath=info['extract_path'],
                   respawns={'attackRespawn':info['attack_respawn'],'defenseRespawn':info['defense_respawn']},
                   **{k:info[k] for k in ('bounds','attackRespawnZone','safezones','trigger','team_zones')})
    (work/'maps.json').write_text(json.dumps({'maps':[catalog,dict(catalog,id='alternate')] if extended else [catalog]}))
    # Use the known, disposable flat world from the dedicated-server checks.
    template = src/'world'
    assert (template/'level.dat').is_file()
    archive = work/info['archive_path']
    archive.parent.mkdir(parents=True,exist_ok=True)
    with ZipFile(archive,'w') as bundle:
        bundle.write(template/'level.dat','world/level.dat')
        bundle.writestr('world/template.txt','fresh')
    # The legacy launcher copies only the base fields.
    (work/'mapinfo.json').write_text(json.dumps({k:v for k,v in info.items() if k not in ('trigger','team_zones')}))


def start_redis(port):
    archive = build/'deps/embedded-redis-1.4.3.jar'
    assert hashlib.sha256(archive.read_bytes()).hexdigest() == 'ffbc63265c60d25dee453d6f656b527d98200d98657c6a0ab4dec4ea2c3a5cd6'
    with ZipFile(archive) as jar:
        server = jar.extract('redis-server-5.0.14.1-windows-amd64.exe', work)
    redis,log = start('redis',[server,'--bind','127.0.0.1','--port',str(port),'--protected-mode','yes','--save','','--appendonly','no',
        '--rename-command','MGET',''])  # Production permissions allow GET inside MULTI, not MGET.
    for _ in range(60):
        if redis.poll() is not None:
            raise RuntimeError(log.read_text(errors='replace'))
        try:
            if b'+PONG' in command(port, 'PING'):
                return
        except OSError:
            time.sleep(.12)
    raise RuntimeError('No local Redis')


def game(name):
    if training or extended:
        proc,log = start(name,java+['-Xmx192m','-jar',str(proxy_build/prepare_jar),'--serve','nogui'])
    else:
        proc,log = start(name,java+['-Xms512m','-Xmx3500m','@libraries/net/neoforged/neoforge/21.1.268/win_args.txt','nogui'])
    wait_for(proc,log,'For help, type')
    print(name, 'ready',flush=True)
    return proc


def smoke_velocity(port, api):
    velocity = proxy_deps/'velocity.jar'
    target = work/'plugins'
    (target/'bStats').mkdir(parents=True)
    (target/'bStats/config.txt').write_text('enabled=false\n')
    shutil.copyfile(proxy_build/proxy_jar,target/'svo.jar')
    if velocity4:
        shutil.copyfile(proxy_deps/'plugins/MiniPlaceholders-Velocity-3.2.0.jar',target/'mini.jar')
    with ZipFile(velocity) as jar:
        config = jar.read('default-velocity.toml').decode()
    config = config.replace('0.0.0.0:25565',f'127.0.0.1:{unused_port()}').replace('factions','game')
    assert '0.0.0.0' not in config and 'bind = "127.0.0.1:' in config
    (work/'velocity.toml').write_text(config, encoding='utf-8')
    (work/'forwarding.secret').write_text(str(uuid.uuid4()))
    settings = {}
    start_redis(port)
    if '--examples' in sys.argv:
        capabilities = Path(sys.argv[sys.argv.index('--examples') + 1]).read_bytes().decode('utf-8')
        assert command(port, 'SET', 'svo:game:event_server:capabilities', capabilities).startswith(b'+OK')
        settings = json.loads((root/'docs/matches/svo-velocity-config.json').read_bytes())
        shutil.copytree(root/'docs/matches/presets', work/'presets')
    settings.update(autogenerated=False, redisUrl=f'redis://127.0.0.1:{port}',backendToken='test-local',
                    backendBaseUrl=f'http://127.0.0.1:{api}')
    (work/'svo-velocity-config.json').write_text(json.dumps(settings))
    proc,log = start('proxy',proxy_java+['-Dterminal.jline=false','-Dterminal.ansi=false','-jar',str(velocity)])
    wait_for(proc,log,'Done (',35)
    if '--redis-recovery' in sys.argv:
        paused, recovered = verify_idle_subscription(proc, log, port, 2)
        # A stale match id must reach the restored roster subscription without
        # disturbing the idle proxy or blocking the next real command.
        assert command(port, 'PUBLISH', 'svo:game:event:trigger_roster_changed', str(uuid.uuid4())) == b':1\r\n'
        print('PASS Velocity re-subscribed to Trigger roster changes', flush=True)
        # Velocity polls for the current match every 10 seconds. Require a *new*
        # successful GET after recovery, independently of the pub/sub connection.
        def reads():
            info = command(port, 'INFO', 'commandstats')
            count = re.search(rb'cmdstat_get:calls=([0-9]+)', info)
            return int(count[1]) if count else 0
        initial = reads()
        deadline = time.monotonic() + 16
        while reads() <= initial:
            if proc.poll() is not None or time.monotonic() > deadline:
                raise RuntimeError('No fresh Velocity GET after Redis resumed')
            time.sleep(.25)
        print('PASS Velocity resumed reading game state after the outage', flush=True)
    for cmd in ('svo status','svo public close','svo ready list','svogame status','svo help'):
        proc.stdin.write((cmd+'\n').encode())
        proc.stdin.flush()
        time.sleep(.65)
    if '--examples' in sys.argv:
        for cmd in ['svo reload', 'svo vote start', 'svo vote results', 'svo vote cancel']:
            proc.stdin.write((cmd+'\n').encode())
            proc.stdin.flush()
            time.sleep(.6)
        # Velocity uses the console encoding on Windows, even with -Dfile.encoding=UTF-8.
        # Check the ordered ASCII identifiers from both start and results.
        ids = settings['voting']['presets']
        rows = [key for line in log.read_bytes().splitlines() for key in ids
                if b']: ' + key.encode('ascii') + b' ' in line]
        assert rows == ids * 2 and len(ids) == 5, rows
        print('PASS example configs and ordered vote against published mode schemas',flush=True)
    from lobby_request import request
    response = request(port, uuid.uuid4())
    assert response['success'] is False and response['message'] == "Игрок вне сети", response
    print('PASS lobby API sender, scoped reply and offline player rejection', flush=True)
    proc.stdin.write(b'shutdown\n')
    proc.stdin.flush()
    assert proc.wait(timeout=30)==0
    data = log.read_text('utf-8',errors='replace')
    assert f'Initializing SvoVelocityPlugin version {proxy_version}' in data
    assert 'LOBBY' in data and 'Unknown command' not in data
    for option in ('/svo setup', '/svo ready', '/svo map'):
        assert option in data, option
    if '--redis-recovery' in sys.argv:
        # testOnBorrow intentionally probes the stalled socket. Only the Jedis
        # validation timeout is expected, and only inside the injected outage.
        raw = log.read_bytes()
        assert b'ERROR' not in raw[:paused] and b'ERROR' not in raw[recovered:]
        assert b'Trigger state sync failed' not in raw[recovered:]
        failures = raw[paused:recovered].splitlines()
        for i, line in enumerate(failures):
            if b'ERROR' in line:
                assert line.endswith(b'ERROR] [redis.clients.jedis.ConnectionFactory]: Error while validating pooled Connection object.'), line
                assert failures[i+1].endswith(b'JedisConnectionException: java.net.SocketTimeoutException: Read timed out')
    else:
        assert 'ERROR' not in data
    with contextlib.suppress(ConnectionResetError):
        command(port,'SHUTDOWN','NOSAVE')
    print('PASS Velocity native plugin loading and Brigadier from console')


def stage(mode,sides):
    lock = work/'svo.json.lock'
    state = json.loads(lock.read_bytes())
    assert state['wipe'] and state['map_to_load']=='trigger_training' and state.get('mode_id','ctf')==mode,state
    if mode=='trigger':
        assert len(state['match_boot_spec']['roster']['sides'])==sides
    previous = set(work.glob('.svo-backup-*'))
    marker = work/'world'/'before-stage.txt'
    marker.write_text('old-world')
    tool = java + ['-jar',str(work/prepare_jar)]
    if mode=='trigger':
        sp.run(tool+['--check','trigger_training',str(sides)],cwd=work,check=True,timeout=20)
        assert marker.exists()
    sp.run(tool,cwd=work,check=True,timeout=20)
    old, = set(work.glob('.svo-backup-*'))-previous
    assert (old/'before-stage.txt').read_text()=='old-world'
    assert not marker.exists() and (work/'world/template.txt').read_text()=='fresh'
    assert json.loads(lock.read_bytes())['wipe'] is False
    sp.run(tool,cwd=work,check=True,timeout=20)
    assert set(work.glob('.svo-backup-*'))-previous=={old}


def verify_idle_subscription(process, out, port, topic_count):
    """Only invoked after start_redis() on this run's private loopback port."""
    assert any(p.poll() is None and p.args[0].endswith('windows-amd64.exe')
               and str(port) in p.args for name, p, log in processes if name == 'redis')
    subscriptions = f'Subscribed to {topic_count} Redis topics'.encode()
    wait_for(process, out, subscriptions.decode(), 15)
    before = out.read_bytes().count(subscriptions)
    # A healthy idle subscription must receive PONG, not keep reconnecting.
    time.sleep(17)
    assert out.read_bytes().count(subscriptions) == before
    stats = command(port, 'INFO', 'commandstats')
    assert re.search(rb'cmdstat_ping:calls=[1-9]', stats), stats
    # No FIN/RST. The kernel still thinks the connection is usable.
    paused = out.stat().st_size
    assert command(port, 'CLIENT','PAUSE','20000').startswith(b'+OK')
    for _ in range(240):
        if process.poll() is not None:
            raise RuntimeError(f'{out.name} exited during Redis outage')
        if out.read_bytes().count(subscriptions) > before:
            break
        time.sleep(.15)
    else:
        raise RuntimeError('No automatic recovery after a silent Redis subscription')
    print('PASS healthy idle stayed connected, silent subscription detected and restored', flush=True)
    return paused, out.stat().st_size


def redis_recovery(first, port):
    verify_idle_subscription(first, work/'first.out', port, game_topics)
    # Force SET to fail on a healthy socket, keeping pub/sub and reads available.
    # Replacing the level or becoming stuck in AwaitingWipe would lose the next test.
    lock = work/'svo.json.lock'
    previous = lock.read_bytes() if lock.exists() else None
    request = 'svo:game:request:pregame_wipe'
    response = 'svo:game:response:pregame_wipe'
    assert command(port,'CONFIG','SET','min-slaves-to-write','1').startswith(b'+OK')
    try:
        assert command(port,'SET','test:rejected','1').startswith(b'-NOREPLICAS')
        with socket.create_connection(('127.0.0.1',port),timeout=12) as listener:
            listener.sendall(f'SUBSCRIBE {response}\r\n'.encode())
            with listener.makefile('rb') as stream:
                def event():
                    assert stream.readline()==b'*3\r\n'
                    result=[]
                    for _ in range(3):
                        head=stream.readline()
                        if head[:1]==b':':
                            result.append(int(head[1:]))
                        else:
                            assert head[:1]==b'$', head
                            result.append(stream.read(int(head[1:])))
                            assert stream.read(2)==b'\r\n'
                    return result
                assert event()==[b'subscribe',response.encode(),1]
                assert command(port,'PUBLISH',request,json.dumps({'map':duo})).startswith(b':1')
                kind,topic,body=event()
                assert (kind,topic)==(b'message',response.encode())
                reply=json.loads(body)
                assert not reply['success'] and 'Карта не заменена' in reply['message'], reply
    finally:
        assert command(port,'CONFIG','SET','min-slaves-to-write','0').startswith(b'+OK')
    assert first.poll() is None
    assert (lock.read_bytes() if lock.exists() else None) == previous
    assert not (work/'svo.json.lock.tmp').exists()
    assert command(port,'GET','svo:game:state').startswith(b'$-1')
    print('PASS refused SET returned a failure, no stale map lock, server available for retry', flush=True)


def run():
    port = unused_port()
    with ThreadingHTTPServer(('127.0.0.1',0),Squads) as service, contextlib.ExitStack() as cleanup:
        threading.Thread(target=service.serve_forever,daemon=True).start()
        cleanup.callback(service.shutdown)
        if '--smoke' in sys.argv:
            smoke_velocity(port,service.server_port)
            return
        setup(port,service.server_port)
        start_redis(port)
        first = game('first')
        if voice:
            wait_for(first, work/'first.out', 'SvoVoice registered proximity and team volumes', 15)
            print('PASS SVC loaded both match voice categories', flush=True)
        if voice_probe:
            try:
                wait_for(first, work/'first.out', 'SVO PROBE PASS complete', 18)
            finally:
                for line in (work/'first.out').read_text('utf-8',errors='replace').splitlines():
                    if 'SVO PROBE' in line:
                        print(line)
            return
        # Interrupt only the subscription on our disposable Redis server.
        subscription = f'Subscribed to {game_topics} Redis topics'
        wait_for(first, work/'first.out', subscription, 15)
        assert command(port, 'CLIENT','KILL','TYPE','pubsub').startswith(b':1')
        for _ in range(80):
            if (work/'first.out').read_bytes().count(subscription.encode()) >= 2:
                break
            time.sleep(.15)
        else:
            raise RuntimeError('No automatic command channel recovery')
        print('PASS server re-subscribed to Redis after disconnect', flush=True)
        if '--redis-recovery' in sys.argv:
            redis_recovery(first,port)
        if '--idle-seconds' in sys.argv:
            idle = int(sys.argv[sys.argv.index('--idle-seconds') + 1])
            assert 0 < idle <= 86400
            subscriptions = subscription.encode()
            before = (work/'first.out').read_bytes().count(subscriptions)
            print(f'Idle test started for {idle}s', flush=True)
            deadline = time.monotonic() + idle
            while time.monotonic() < deadline:
                time.sleep(min(60, max(0, deadline - time.monotonic())))
                assert first.poll() is None
                print(f'Idle remaining {max(0, int(deadline - time.monotonic()))}s', flush=True)
            assert command(port, 'PING').startswith(b'+PONG')
            assert (work/'first.out').read_bytes().count(subscriptions) == before
            print(f'PASS {idle}s idle with no subscription churn', flush=True)
        for jar_name in (prepare_jar, proxy_jar):
            shutil.copyfile(proxy_build/jar_name, work/jar_name)
        shutil.copyfile(proxy_build/'velocity-driver.jar', work/'velocity-driver.jar')
        cp = os.pathsep.join(str(f) for f in (work/'velocity-driver.jar',work/proxy_jar,
                                                  proxy_deps/'velocity.jar'))
        proxy_dir = work/'velocity'
        proxy_dir.mkdir()
        shutil.copyfile(work/'svo-velocity-config.json',proxy_dir/'svo-velocity-config.json')
        shutil.copytree(work/'presets',proxy_dir/'presets')
        driver,output = start('velocity-driver',proxy_java+['-cp',cp,'dev.svocraft.test.TriggerDriverKt',str(port),duo,
            'extended' if extended else 'regular', 'voice' if voice else ''],proxy_dir)
        if extended:
            wait_for(driver,output,'FLOW EXTENDED DONE',1200)
            assert driver.wait(timeout=20) == 0
            first.stdin.write(b'stop\n')
            first.stdin.flush()
            assert first.wait(timeout=55) == 0
            backups = list((work/'maps/backups').glob('*.zip'))
            assert len(backups)==3
            assert not (work/'svo-edit.pending.json').exists() and not (work/'svo-edit.result.json').exists()
            with ZipFile(work/'maps/forked.zip') as archive:
                assert 'level.dat' in archive.namelist()
                assert '.svo-disposable' not in archive.namelist()
            assert (work/'world/template.txt').read_text()=='fresh'
            records = [[json.loads(row) for row in p.read_bytes().splitlines()]
                       for p in (work/'svogame_metrics').glob('*/timeline.ndjson') if p.parent.name!='nogame']
            assert len(records) == 3  # Cancelled during STARTING never reaches the metrics timeline.
            ends = {rows[0]['modeId']: rows[-1] for rows in records}
            assert ends['extraction']['reason'] == 'cancelled'
            assert ends['ctf']['winningTeam'] == 'Defense'
            assert ends['trigger']['reason'] == 'manual' and ends['trigger']['winningTeam'] == 'blue'
            print('\n'.join(line for line in output.read_text('utf-8',errors='replace').splitlines() if 'FLOW PASS' in line))
            print('PASS Extraction, live editor, restore, manual CTF and public Trigger',flush=True)
            with contextlib.suppress(ConnectionResetError):
                command(port,'SHUTDOWN','NOSAVE')
            return
        wait_for(driver,output,'FLOW PASS 3 sides',32)
        if training:
            wait_for(driver,output,'FLOW PASS roster transfer',175)
        else:
            assert first.wait(timeout=45) == 0
            stage('trigger',3)
            second = game('second')
            wait_for(driver,output,'FLOW PASS next draft',75)
            assert second.wait(timeout=45) == 0
        cfg = json.loads((work/'svo_game_config.json').read_bytes())
        cfg['trigger']['timeoutSeconds']=7
        (work/'svo_game_config.json').write_text(json.dumps(cfg))
        if training:
            wait_for(driver,output,'FLOW PASS timeout and return',240)
            wait_for(driver,output,'FLOW PASS CTF transfer',175)
            fourth = first
            panel = (work/'first.out').read_text('utf-8',errors='replace')
            assert panel.count('Prepared trigger_training for trigger') == (2 if duo == 'trigger_training' else 1)
            assert f'Prepared {duo} for trigger' in panel
            assert panel.count(f'Prepared {duo} for ctf') == 1
            assert panel.count('Loaded 1 tabs and 0 spawn platforms') >= 3
            assert not list(work.glob('.svo-backup-*')) and not list(work.glob('.svo-load-*'))
            assert (work/'svo_game/.svo-disposable').read_text() == 'svo_game'
            with ZipFile(training/f'maps/{duo}.zip') as archive:
                assert (work/'svo_game/svocraft/maps/map.png').read_bytes() == archive.read('svocraft/maps/map.png')
            assert json.loads((work/'mapinfo.json').read_bytes())['map_id'] == duo
            print(f'PASS 3 consecutive panel restarts, training -> {duo} (Trigger, CTF), no staging residue', flush=True)
        else:
            stage('trigger',2)
            third = game('third')
            wait_for(driver,output,'FLOW PASS timeout and return',75)
            assert third.wait(timeout=45)==0
            stage('ctf',2)
            fourth = game('fourth')
            wait_for(driver,output,'FLOW PASS CTF transfer',45)
        fourth.stdin.write(b'svoctf win attack\n')
        fourth.stdin.flush()
        wait_for(driver,output,'FLOW DONE',75)
        assert driver.wait(timeout=15)==0
        print('\n'.join(line[line.index('FLOW PASS'):] for line in output.read_text('utf-8',errors='replace').splitlines() if 'FLOW PASS' in line))
        fourth.stdin.write(b'stop\n')
        fourth.stdin.flush()
        assert fourth.wait(timeout=45)==0
        histories = [p for p in (work/'svogame_metrics').glob('*/timeline.ndjson') if p.parent.name!='nogame']
        assert len(histories)==3, histories
        results = {}
        for history in histories:
            events = [json.loads(line) for line in history.read_bytes().splitlines()]
            assert events[-1]['type']=='game_ended'
            if events[0].get('modeId')=='trigger':
                results[events[-1]['reason']]=events[-1]
            else:
                assert events[-1]['winningTeam']=='Attack'
        assert results['cancelled']['scores']=={'blue':0,'red':0,'green':0}
        assert results['timeout']['scores']=={'blue':0,'red':0}
        assert results['timeout'].get('winningTeam') is None
        with contextlib.suppress(OSError):
            command(port,'SHUTDOWN','NOSAVE')
        (work/'passed').write_text('trigger + trigger + ctf')
        print('PASS trigger lobby, packet correlation, restart, late players, transfer, cancellation and return',flush=True)


if __name__ == '__main__':
    try:
        run()
    except Exception:
        for name,proc,log in processes:
            print(name, ascii(log.read_text('utf-8',errors='replace')[-1600:]))
        raise
    finally:
        for name,proc,log in reversed(processes):
            if proc.poll() is None:
                if name in ('first','second','third','fourth'):
                    with contextlib.suppress(Exception):
                        proc.stdin.write(b'stop\n')
                        proc.stdin.flush()
                        proc.wait(timeout=28)
                if proc.poll() is None:
                    proc.terminate()
                    proc.wait(timeout=15)
