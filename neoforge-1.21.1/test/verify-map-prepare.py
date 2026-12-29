"""Verify the pre-start utility against bad maps in a private test world."""
import copy
import sys
import json
import os
from pathlib import Path
import subprocess as sp
import tempfile
from uuid import uuid4
import warnings
from zipfile import ZipFile

root = Path(__file__).resolve().parents[1]
sys.path.insert(0,str(root))
from mod_artifacts import prepare_jar
build = root / 'build'
work = Path(tempfile.mkdtemp(prefix='prepare-test-', dir=build))
tool = ['java', '-XX:ActiveProcessorCount=2', '-Dfile.encoding=UTF-8', '-jar',
        os.environ.get('SVO_PREPARE_JAR', str(build / prepare_jar))]
example = json.loads((root / 'docs/mapinfo-trigger.example.json').read_text('utf-8'))
catalog = dict(id=example['map_id'], archivePath='new.zip', extractPath='world',
               **{k:example[k] for k in ('bounds', 'trigger', 'safezones', 'team_zones')})
level = (build / 'dedicated-bounds/world/level.dat').read_bytes()
live = work / 'world'
live.mkdir()
(live / 'level.dat').write_bytes(level)
(live / 'old.txt').write_text('previous')
settings = work / 'server.properties'
settings.write_text('level-name=world\n')
meta = work / 'mapinfo.json'
meta.write_text('{"previous":true}')
maps = work / 'maps.json'
archive = work / 'new.zip'
lock = work / 'svo.json.lock'
spec = dict(matchId=str(uuid4()), modeId='trigger', mapId=catalog['id'],
            roster={'sides':[{'id':k} for k in ('red', 'blue', 'green')]})
message = dict(map_to_load=catalog['id'], mode_id='trigger', wipe=True, match_boot_spec=spec)
check = ['--check', catalog['id'], '3']
checks = 0


def verify(ok, *args, unchanged=True):
    global checks
    previous = lock.read_bytes() if lock.exists() else None
    proc = sp.run(tool + list(args), cwd=work, stdout=sp.PIPE, stderr=sp.STDOUT, timeout=30)
    assert (proc.returncode == 0) == ok, (ok, args, proc.stdout[-600:])
    assert not list(work.glob('.svo-load-*')) and not list(work.glob('.svo-write-*'))
    if unchanged:
        assert previous == (lock.read_bytes() if lock.exists() else None)
        assert meta.read_text() == '{"previous":true}'
        assert (live / 'old.txt').read_text() == 'previous'
        assert (live / 'level.dat').read_bytes() == level
        assert not list(work.glob('.svo-backup-*'))
        assert not (work / 'outside').exists()
    checks += 1


def write(*files):
    with warnings.catch_warnings(), ZipFile(archive, 'w') as zip_file:
        warnings.simplefilter('ignore', UserWarning)
        for key, data in files:
            zip_file.writestr(key, data)


def make_catalog(*entries):
    maps.write_text(json.dumps({'maps': entries}))


verify(True)  # No pending launch
lock.write_text('bad')
verify(False)
lock.write_text(json.dumps({**message, 'mode_id':'invented'}))
make_catalog(catalog)
valid = ('level.dat', level)
write(valid)
verify(False)
lock.write_text(json.dumps(message))
verify(True, *check)
verify(False, '--check', catalog['id'], '4')
for settings_line in ('level-name=../outside', 'level-name=other'):
    settings.write_text(settings_line)
    verify(False)
settings.write_text('level-name=world\n')
make_catalog()
verify(False)
make_catalog(catalog, catalog)
verify(False)
for issue in ('spawn', 'dimension', 'size', 'safezone', 'speed', 'forbidden'):
    bad = copy.deepcopy(catalog)
    params = bad['trigger']
    if issue == 'spawn':
        del params['spawns']['green']
    elif issue == 'dimension':
        params['spawns']['green']['dimension'] = 'minecraft:the_end'
    elif issue == 'size':
        params['triggerSize'] = params['areaSize']
    elif issue == 'safezone':
        bad['safezones'] = [bad['bounds']]
    elif issue == 'speed':
        params['speed'] = 0
    else:
        bad['team_zones']['green']['forbidden_zones'] = [bad['bounds']]
    make_catalog(bad)
    verify(False)
make_catalog(catalog)
for entries in [
    [('readme', 'empty')],
    [('level.dat', b'')],
    [('level.dat', b'not nbt')],
    [valid, ('world/level.dat', level)],
    [valid, ('region/data', 'one'), ('region/data', 'two')],
    [valid, ('../outside', 'bad')],
    [valid, ('/outside', 'bad')],
    [valid, ('a!b', 'bad')],
    [valid, ('.svo-disposable', 'world')],
    [('one/level.dat', level), ('two/config', 'bad')],
]:
    write(*entries)
    if entries[-1][0] == 'a!b':
        # zipfile replaces backslashes on Windows during archive creation.
        archive.write_bytes(archive.read_bytes().replace(b'a!b', b'a\\b'))
    verify(False)
write(valid, ('region/example', b'unique value'))
archive.write_bytes(archive.read_bytes().replace(b'unique value', b'broken value'))
verify(False, *check)
verify(False)
write(valid, ('session.lock', b'ignore'), ('region/new', b'ok'))
verify(True, *check)
verify(True, unchanged=False)
verify(True, unchanged=False)
backup, = work.glob('.svo-backup-*')
assert (backup / 'old.txt').read_text() == 'previous'
assert not (live / 'session.lock').exists()
assert (live / 'region/new').read_bytes() == b'ok'
assert not json.loads(lock.read_bytes())['wipe']
assert json.loads(meta.read_bytes())['trigger'] == catalog['trigger']
print('PASS', checks, 'prepare-map checks, bad locks, invalid maps, corrupt ZIP, CRC, backup and idempotence')

# Exercise the exact panel command, with a stub game JVM requesting a world change on exit.
(work / 'PanelGame.java').write_text("""
import java.nio.file.*;
public class PanelGame {
    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !args[0].equals("nogui")) throw new AssertionError();
        Files.writeString(Path.of("boots"), "1", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        if (Files.exists(Path.of("request"))) {
            Files.move(Path.of("request"), Path.of("svo.json.lock"), StandardCopyOption.REPLACE_EXISTING);
        }
        if (Files.exists(Path.of("fail"))) System.exit(17);
    }
}
""", encoding='ascii')
sp.run(['javac', 'PanelGame.java'], cwd=work, check=True)
(work / 'neoforge_args.txt').write_text('-cp . PanelGame\n')
serve = tool + ['--serve', 'nogui']
boots = work / 'boots'
(live / '.svo-disposable').write_text('world')
(live / 'superseded').touch()
(work / 'request').write_text(json.dumps(message))
sp.run(serve, cwd=work, check=True, timeout=30)
assert boots.read_text() == '11' and not json.loads(lock.read_bytes())['wipe']
assert set(work.glob('.svo-backup-*')) == {backup} and not (live / 'superseded').exists()
assert (live / '.svo-disposable').read_text() == 'world'
(work / 'fail').touch()
(work / 'request').write_text(json.dumps(message))
assert sp.run(serve, cwd=work, timeout=30).returncode == 17
assert boots.read_text() == '111' and json.loads(lock.read_bytes())['wipe']
lock.write_text('broken')
assert sp.run(serve, cwd=work, stderr=sp.PIPE, timeout=30).returncode != 0
assert boots.read_text() == '111'
(work / 'fail').unlink()
(work / 'request').unlink(missing_ok=True)
(live / '.svo-disposable').write_text('different-world')
lock.write_text(json.dumps(message))
sp.run(serve, cwd=work, check=True, timeout=30)
retained, = set(work.glob('.svo-backup-*')) - {backup}
assert (retained / '.svo-disposable').read_text() == 'different-world'
assert not (live / '.svo-disposable').exists()
assert not list(work.glob('.svo-load-*')) and not list(work.glob('.svo-write-*'))
print('PASS panel: requested restart, normal stop, nonzero exit, invalid lock')
print('PASS panel: discard only marked ephemeral worlds, preserve unknown worlds and previous backups')

# Two entries sharing one ZIP. Always work under the private server fixture above.
import re
folder = work/'maps'
folder.mkdir()
source = folder/'base.zip'
rows = [{**catalog, 'id': f'voiskagrad_{n}', 'archivePath': 'maps/base.zip', 'custom': {'teams': n}}
        for n in (2, 3)]
initial = {'other': 42, 'maps': rows}
maps.write_text(json.dumps(initial))
with ZipFile(source, 'w') as z:
    z.writestr('folder/level.dat', level)
    z.writestr('folder/region/r.0.0.mca', b'original')
previous = source.read_bytes()
editing = {**message, 'purpose': 'MAP_EDIT', 'map_to_load': rows[1]['id'],
           'match_boot_spec': {**spec, 'mapId': rows[1]['id']}}
lock.write_text(json.dumps(editing))
sp.run(tool, cwd=work, check=True, timeout=30)
session = spec['matchId']
region = live/'region/r.0.0.mca'
region.write_bytes(b'changed')
for user in ('advancements','stats','playerdata'):
    (live/user).mkdir(exist_ok=True)
    (live/user/'private').write_text('must not ship')
(live/'.svo-disposable').write_text('world')
(live/'session.lock').touch()
backups = folder/'backups'
job = work/'svo-edit.pending.json'
result = work/'svo-edit.result.json'


def do_edit(action, target=None, ok=True, **extra):
    request = dict(action=action, sessionId=session if action != 'restore' else None, map=rows[1]['id'],
                   requestId=str(uuid4()), archivePath='maps/base.zip', affected=[r['id'] for r in rows], target=target)
    request.update(extra)
    job.write_text(json.dumps(request))
    before = (maps.read_bytes(), source.read_bytes(), region.read_bytes(), meta.read_bytes())
    sp.run(tool, cwd=work, check=True, timeout=30, stdout=sp.PIPE, stderr=sp.PIPE)
    assert not job.exists()
    response = json.loads(result.read_bytes())
    result.unlink()
    assert response['requestId'] == request['requestId'] and response['success'] is ok, response
    if not ok:
        assert before == (maps.read_bytes(), source.read_bytes(), region.read_bytes(), meta.read_bytes())
    assert not list(folder.glob('.svo-archive-*'))
    return response


do_edit('save', ok=False, affected=[rows[1]['id']])
do_edit('save', ok=False, sessionId=str(uuid4()))
do_edit('saveas', '../outside', ok=False)
do_edit('saveas', 'base.zip', ok=False)
cfg = work/'svo_game_config.json'
for key in ('maxZipBytes', 'maxWorldBytes', 'maxEntries', 'maxLevelBytes'):
    cfg.write_text(json.dumps({'archives': {key: 1}}))
    do_edit('save', ok=False)
cfg.unlink()
(live/'level.dat').write_bytes(b'invalid')
do_edit('save', ok=False)
(live/'level.dat').write_bytes(level)
assert not list(backups.glob('*.zip'))
do_edit('save')
backup1, = backups.glob('*.zip')
assert re.fullmatch(r'base_\d{4}-\d\d-\d\d_\d\d-\d\d-\d\d-\d{3}(-\d+)?\.zip',backup1.name)
assert backup1.read_bytes() == previous
assert json.loads(maps.read_bytes()) == initial
with ZipFile(source) as z:
    assert set(z.namelist()) == {'level.dat','region/r.0.0.mca'}
    assert z.read('region/r.0.0.mca') == b'changed'
changed = source.read_bytes()
region.write_bytes(b'forked')
do_edit('saveas', 'separate')
backup2, = set(backups.glob('*.zip')) - {backup1}
assert backup2.read_bytes() == changed and source.read_bytes() == changed
after = json.loads(maps.read_bytes())
assert after['maps'][0] == rows[0] and after['other'] == 42
assert after['maps'][1] == {**rows[1], 'archivePath':'maps/separate.zip'}
assert json.loads(meta.read_bytes())['archive_path'] == 'maps/separate.zip'
fork = folder/'separate.zip'
with ZipFile(fork) as z:
    assert z.read('region/r.0.0.mca') == b'forked'
do_edit('restore', backup1.name, map=rows[0]['id'], affected=[rows[0]['id']])
assert source.read_bytes() == previous
do_edit('restore', backup2.name, affected=[rows[1]['id']], archivePath='maps/separate.zip')
assert fork.read_bytes() == changed
assert len(list(backups.glob('*.zip'))) == 4
(backups/'corrupt.zip').write_bytes(b'invalid')
do_edit('restore', 'corrupt.zip', ok=False, map=rows[0]['id'], affected=[rows[0]['id']])
assert source.read_bytes() == previous and region.read_bytes() == b'forked'
print('PASS editor: shared ZIP, saveas isolation, metadata, archive limits, failed jobs, backups and both restores')
