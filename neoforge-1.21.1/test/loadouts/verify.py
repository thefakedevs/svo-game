"""Run a loadout probe in a fresh copy of an offline NeoForge test fixture.

From ports/game-suite after ./build.ps1 -Module shop:
  python test/loadouts/verify.py client build/compass-preview-1229
  python test/loadouts/verify.py game build/shop-debt-audit/dedicated
  python test/loadouts/verify.py lobby build/shop-debt-audit/dedicated

Use a trusted suite test fixture with launch.args and mods. The client fixture also
needs the disposable saves/Preview map. No personal account or multiplayer login.
"""
from pathlib import Path
import argparse
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
SUITE = HERE.parents[1]
BUILD = SUITE / "build"
sys.path.insert(0, str(SUITE))
from mod_artifacts import mod_jar
from deploy.server_settings import shop_loadouts


def lines(path):
    return [s.strip('"') for s in path.read_text('utf-8-sig').splitlines()]


def arguments(path, args):
    path.write_text(''.join(f'"{arg}"\n' for arg in args), 'utf-8')


def stage(source, root, role):
    client = role == 'client'
    game = role != 'lobby'
    for folder in ('config', 'mods', 'classes', 'shots'):
        (root / folder).mkdir()
    if client:
        launch = lines(source / 'launch.args')
        assert launch[launch.index('--username')+1] == 'SvoPackDemo'
        assert launch[launch.index('--accessToken')+1] == '0'
        assert not set(launch) & {'--server', '--quickPlayMultiplayer', '--quickPlayRealms'}
        launch[launch.index('--gameDir')+1] = root.as_posix()
        arguments(root / 'launch.args', ['-Dsvo.suite.loadout=true', *launch])
        for file in ('options.txt', 'config/fml.toml', 'config/svo-trigger-client.toml'):
            if (source / file).exists():
                shutil.copyfile(source / file, root / file)
        world = root / 'saves/Preview'
        shutil.copytree(source / 'saves/Preview', world, ignore=shutil.ignore_patterns('session.lock'))
        destination = world
    else:
        props = (source / 'server.properties').read_text('utf-8').splitlines()
        assert {'server-ip=127.0.0.1', 'server-port=0', 'enable-rcon=false', 'enable-query=false'} <= set(props)
        for file in ('eula.txt', 'server.properties', 'launch.args'):
            shutil.copyfile(source / file, root / file)
        shutil.copytree(source / 'libraries', root / 'libraries')
        destination = root / 'config'
    shutil.copyfile(SUITE / 'deploy/shop/svo_void/svoshop.json', destination / 'svoshop.json')
    common = f'serverEnabled = {str(game).lower()}\n'.encode() + b'[rewards]\nfragReward = 2000\n'
    updated = shop_loadouts(common, game=game)
    assert shop_loadouts(updated, game=game) == updated
    (root / 'config/svoshop-common.toml').write_bytes(updated)
    for jar in (source / 'mods').glob('*.jar'):
        if jar.name.startswith(('svoshop', 'loadoutprobe', 'loadoutserverprobe', 'compasspreview', 'shopdebtprobe', 'suite-probe')):
            continue
        shutil.copyfile(jar, root / 'mods' / jar.name)
    shutil.copyfile(mod_jar('svoshop'), root / 'mods/svoshop.jar')


def compile_probe(root, client):
    args = lines(BUILD / 'shop.args')
    args = args[:args.index('-d')]
    i = args.index('-classpath') + 1
    args[i] = (BUILD / 'shop').as_posix() + os.pathsep + args[i]
    probe = 'LoadoutProbe' if client else 'LoadoutServerProbe'
    args += ['-Xfriend-paths=' + (BUILD / 'shop').as_posix(), '-d', 'classes', (HERE / f'{probe}.kt').as_posix()]
    if not client:
        args.append((HERE.parent / 'src/main/kotlin/dev/svocraft/test/ShopLifeAudit.kt').as_posix())
    arguments(root / 'probe.args', args)
    subprocess.run(['java', '-XX:ActiveProcessorCount=4', '-Xmx1500m', '@probe.args'], cwd=root, check=True)
    metadata = ('modLoader="kotlinforforge"\nloaderVersion="[5,6)"\nlicense="All rights reserved"\n'
                f'[[mods]]\nmodId="{probe.lower()}"\nversion="1"\ndisplayName="Shop QA"\n')
    with zipfile.ZipFile(root / 'mods/loadoutprobe.jar', 'w', zipfile.ZIP_DEFLATED) as jar:
        for path in (root / 'classes').rglob('*'):
            if path.is_file():
                jar.write(path, path.relative_to(root / 'classes').as_posix())
        jar.writestr('META-INF/neoforge.mods.toml', metadata)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('role', choices=('client', 'game', 'lobby'))
    parser.add_argument('fixture', type=Path)
    args = parser.parse_args()
    client = args.role == 'client'
    root = Path(tempfile.mkdtemp(dir=BUILD, prefix='loadouts-' + args.role + '-'))
    print('Disposable fixture:', root, flush=True)
    stage(args.fixture.resolve(), root, args.role)
    compile_probe(root, client)
    log = root / 'run.log'
    with log.open('wb') as out:
        result = subprocess.run(['java', '-Dsvo.loadout.role=' + args.role, '@launch.args'], cwd=root,
                                stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT, timeout=360,
                                creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
    data = log.read_text('utf-8', errors='replace')
    for line in data.splitlines():
        if 'LOADOUT PASS' in line or 'LOADOUT FAIL' in line or 'SUITE PASS' in line:
            print(line)
    target = 'LOADOUT PASS ' + ('complete' if client else args.role)
    if result.returncode or target not in data:
        raise SystemExit(f'Check {log}')
    if client:
        for name in ('saved', 'last', 'tab', 'replace', 'options', 'large-gui',
                     'inventory-only', 'no-gun-replace', 'no-gun-saved'):
            assert (root / f'shots/{name}.png').stat().st_size > 10000


if __name__ == '__main__':
    main()
