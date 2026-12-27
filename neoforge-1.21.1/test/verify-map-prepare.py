"""Verify the pre-start utility against bad maps in a private test world."""
import copy
import json
import os
from pathlib import Path
import subprocess as sp
import tempfile
from uuid import uuid4
import warnings
from zipfile import ZipFile

root = Path(__file__).resolve().parents[1]
build = root / 'build'
work = Path(tempfile.mkdtemp(prefix='prepare-test-', dir=build))
tool = ['java', '-XX:ActiveProcessorCount=2', '-Dfile.encoding=UTF-8', '-jar',
        os.environ.get('SVO_PREPARE_JAR', str(build / 'svo-prepare-map-1.2.0-test.1.jar'))]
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
