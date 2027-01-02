"""Build the standalone Velocity plugin with the shared wire types of this SVO release."""
import argparse
import sys
import os
from pathlib import Path
import subprocess as sp
import tempfile
from zipfile import ZipFile, ZIP_DEFLATED

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root))
from mod_artifacts import prepare_jar, proxy_jar
build = root / 'build'
deps = build / 'deps'
source = root / 'proxy/src/main'
lm_api = root.parents[1] / 'LM/stage0-artifacts/0.5-api/LittleMiceControllerApi-1.0.0.jar'
neoplay_api = root.parents[1] / 'Neoplay/stage-4a-artifacts/neoplay-0.0.7-1.21.1-neoforge-svo.5-all.jar'


if not lm_api.is_file():
    lm_api = root.parents[1] / 'LM/LittleMiceController/api-client/build/libs/LittleMiceControllerApi-1.0.0.jar'
if not neoplay_api.is_file():
    neoplay_api = root.parents[1] / 'Neoplay/build/libs' / neoplay_api.name


def liberty_api():
    # Compile only. Loading a second copy of the API breaks the Omnibus registry.
    import hashlib
    import urllib.request
    path = deps / 'LibertyBans_Release-1.2.0-M1.jar'
    url = 'https://github.com/A248/LibertyBans/releases/download/1.2.0-M1/' + path.name
    data = path.read_bytes() if path.exists() else urllib.request.urlopen(url, timeout=60).read()
    if hashlib.sha256(data).hexdigest() != '0ffc1ebea7ef753a10a04a9f462c52c8815a43ae0eac716f474fe9655b389951':
        raise ValueError('Unexpected LibertyBans API checksum')
    if not path.exists():
        path.write_bytes(data)
    return path


def require_file(path):
    if not path.is_file():
        raise FileNotFoundError(path)
    return path


def cached(group, artifact, version):
    name = f'{artifact}-{version}.jar'
    if (deps/'proxy'/name).is_file():
        return deps/'proxy'/name
    home = Path(os.environ.get('GRADLE_USER_HOME', Path.home()/'.gradle'))
    cached = home/'caches/modules-2/files-2.1'/group/artifact/version
    return next(cached.glob('*/'+name), deps/'proxy'/name)


def jars():
    for pattern in ('kff/kotlin-stdlib-*.jar', 'kff/kotlinx-coroutines-*.jar',
                    'kff/kotlinx-serialization-*.jar', 'runtime/kotlinx-datetime-*.jar',
                    'runtime/jedis-*.jar', 'runtime/commons-pool2-*.jar',
                    'runtime/json-*.jar','runtime/koin-core-*.jar','runtime/stately-*.jar'):
        matches = sorted(deps.glob(pattern))
        if not matches:
            raise RuntimeError(f'Missing {pattern}. Run prepareDeps and build.ps1 first.')
        yield from matches
    yield require_file(cached('com.squareup.okhttp3', 'okhttp', '4.12.0'))
    yield require_file(cached('com.squareup.okio', 'okio-jvm', '3.6.0'))


def package(classes, libs, startup=False):
    files = {}
    services = {}
    for folder in ([classes] if startup else [classes, source/'resources']):
        for file in sorted(folder.rglob('*')):
            if file.is_file():
                files[file.relative_to(folder).as_posix()] = file.read_bytes()
    files['META-INF/LICENSE-svo'] = (root/'proxy/LICENSE').read_bytes()
    for jar in libs:
        with ZipFile(jar) as archive:
            for name in archive.namelist():
                if name.endswith(('/', 'module-info.class', '.SF', '.DSA', '.RSA')) or name.upper() == 'META-INF/MANIFEST.MF':
                    continue
                if name.startswith('META-INF/services/'):
                    services.setdefault(name, []).extend(archive.read(name).splitlines())
                elif name not in files:
                    files[name] = archive.read(name)
    if not startup:
        # API 0.5 requires the JDK-only client wrapper in the consumer JAR, but never the controller.
        with ZipFile(require_file(lm_api)) as archive:
            for name in archive.namelist():
                if name.startswith('dev/baechka/littlemiceclient/') and name.endswith('.class'):
                    files[name] = archive.read(name)
    for name, entries in services.items():
        files[name] = b'\n'.join(dict.fromkeys(entries))+b'\n'
    if startup:
        files['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\nMain-Class: ru.lavafrai.svogame.startup.PrepareMapKt\r\n\r\n'
    else:
        assert 'velocity-plugin.json' in files
        wrapper_classes = {
            'dev/baechka/littlemiceclient/LittleMiceClient.class',
            'dev/baechka/littlemiceclient/ReportResult.class',
            'dev/baechka/littlemiceclient/ReportResult$Status.class',
        }
        assert wrapper_classes <= files.keys()
        assert not any(k.startswith('dev/baechka/littlemicecontroller/') for k in files)
    assert not any('/gameMod/' in k or '/test/' in k or k.startswith('net/minecraft/') for k in files)
    with ZipFile(out.with_suffix('.tmp'), 'w', compression=ZIP_DEFLATED) as jar:
        for name, data in sorted(files.items()):
            jar.writestr(name, data)
    out.with_suffix('.tmp').replace(out)
    print(out)


if __name__ == '__main__':
    args = argparse.ArgumentParser()
    args.add_argument('--startup', action='store_true', help='Build the pre-start map preparation utility')
    args.add_argument('--test', action='store_true')
    args.add_argument('--integration', action='store_true', help="Compile a driver for test/verify-trigger-proxy.py")
    args.add_argument('--stage6-archive', action='store_true',
                      help="Run the opt-in Stage 6 B6 archive transport driver")
    args.add_argument('--velocity4', action='store_true',
                      help='Build against Velocity 4 and MiniPlaceholders 3 in build/deps/velocity4')
    args.add_argument('--test-punishments', action='store_true', help='Run the Velocity moderation contract tests')
    ns = args.parse_args()
    if ns.test_punishments:
        ns.test = True
    stage6_archive = ns.stage6_archive
    if ns.velocity4:
        build = build / 'velocity4'
        build.mkdir(exist_ok=True)
    out = build / proxy_jar
    compiler = os.pathsep.join(map(str, sorted((deps/'compiler').glob('*.jar'))))
    plugin, = (deps/'plugin').glob('*.jar')
    libraries = list(jars())
    sources = [source/'kotlin', root/'runtime/src/main/kotlin/ru/lavafrai/svogame/shared']
    test_files = []
    if ns.startup:
        out = build/prepare_jar
        libraries = [f for f in libraries if f.name.startswith(('kotlin-stdlib-', 'kotlinx-serialization-', 'kotlinx-datetime-'))]
        cp = os.pathsep.join(map(str, libraries))
        sources[0] = root/'startup/src/main/kotlin'
    else:
        api = deps / ('velocity4' if ns.velocity4 else 'velocity')
        mini = '3.2.0' if ns.velocity4 else '2.2.4'
        provided = [require_file(deps/'compiler/annotations-13.0.jar'), require_file(api/'velocity.jar'),
                    require_file(api/f'plugins/MiniPlaceholders-Velocity-{mini}.jar'),
                    require_file(cached('net.luckperms', 'api', '5.5')),
                    require_file(lm_api), liberty_api()]
        cp = os.pathsep.join(map(str, provided + libraries))
        if ns.integration:
            cp = str(require_file(out)) + os.pathsep + cp
            sources = [root/'proxy/src/integration/kotlin']
        elif ns.test or stage6_archive:
            sources.append(root/'proxy/src/test/kotlin')
            test_files = [
                root/'game/src/main/kotlin/ru/lavafrai/svogame/gameMod/common/replay/ReportArchiveClient.kt',
                root/'game/src/main/kotlin/ru/lavafrai/svogame/gameMod/common/replay/ReportArchiveWorker.kt',
            ]
            provided.append(require_file(neoplay_api))
            cp = os.pathsep.join(map(str, provided + libraries))
    with tempfile.TemporaryDirectory(dir=build, prefix='velocity-') as stage:
        if not (ns.startup or ns.integration):
            # Identical picture framing on Velocity and NeoForge. No client classes in the plugin.
            picture_dir = root/'runtime/src/main/java/ru/lavafrai/svogame/shared/pictures'
            java = list(sorted(picture_dir.glob('*.java')))
            if ns.test or stage6_archive:
                java.extend(sorted((root/'game/src/main/java/ru/lavafrai/svogame/gameMod/common/client/lobby').glob('*.java')))
            sp.run(['javac', '-proc:none', '--release', '21', '-encoding', 'UTF-8', '-d', stage, *map(str, java)], check=True)
            cp = stage + os.pathsep + cp
        flags = ['-cp', compiler, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
                 '-no-stdlib', '-no-reflect', '-jvm-target', '21', '-module-name', 'svo-velocity',
                 '-opt-in=kotlin.time.ExperimentalTime', '-Xplugin='+str(plugin),
                 '-classpath', cp, '-d', stage]
        flags += [str(file) for folder in sources for file in sorted(folder.rglob('*.kt'))
                  if not (ns.startup and file.parent.name == 'redis')]
        flags += [str(file) for file in test_files]
        argfile = Path(stage)/'velocity.args'
        argfile.write_text('\n'.join('"'+arg.replace('\\','/')+'"' for arg in flags), encoding='utf-8')
        sp.run(['java','-XX:ActiveProcessorCount=4','-Xmx1500m','@'+str(argfile)],check=True)
        argfile.unlink()
        if stage6_archive:
            test_cp = stage+os.pathsep+cp
            sp.run(['java', '-Djava.awt.headless=true', '-cp', test_cp,
                    'dev.svocraft.test.Stage6ReportArchiveDriverKt'], check=True, cwd=stage)
        elif ns.integration:
            sp.run(['jar','--create','--file',str(build/'velocity-driver.jar'),'-C',stage,'.'],check=True)
        elif ns.test_punishments:
            sp.run(['java', '-cp', cp, 'dev.svocraft.test.PunishmentTestKt'], check=True, cwd=stage)
        elif ns.test:
            test_cp = stage+os.pathsep+cp
            sp.run(['java', '-Djava.awt.headless=true', '-Dsvo.match.examples='+str(root/'docs/matches'),
                    '-cp', test_cp, 'dev.svocraft.test.TriggerLobbyTestKt'], check=True, cwd=stage)
            without_luckperms = os.pathsep.join(entry for entry in test_cp.split(os.pathsep)
                                                if Path(entry).name != 'api-5.5.jar')
            sp.run(['java', '-Djava.awt.headless=true', '-cp', without_luckperms,
                    'dev.svocraft.test.ReportLinkageTestKt'], check=True, cwd=stage)
            without_neoplay = os.pathsep.join(entry for entry in test_cp.split(os.pathsep)
                                              if Path(entry).name != neoplay_api.name)
            sp.run(['java', '-Djava.awt.headless=true', '-cp', without_neoplay,
                    'dev.svocraft.test.ReportArchiveLinkageTestKt'], check=True, cwd=stage)
            if ns.velocity4 and os.environ.get('SVO_PROXY_JAVA'):
                sp.run([os.environ['SVO_PROXY_JAVA'], '-Djava.awt.headless=true',
                        '-Dsvo.match.examples='+str(root/'docs/matches'), '-cp', stage+os.pathsep+cp,
                        'dev.svocraft.test.PictureChannelTestKt'], check=True, cwd=stage)
        else:
            package(Path(stage),libraries,ns.startup)
