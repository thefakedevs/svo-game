"""Test launcher routing without joining a server. Optional public profile reads use the launcher agent."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess as sp
import tempfile
import tomllib
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
BUILD = ROOT / "build"
SUITE = ROOT.parent / "game-suite"
KEY_PRESET = Path("svo-profile/keys.properties")
KEY_HISTORY = Path("config/svocraft/applied-keys.properties")
KEY_PRESET_SOURCE = ROOT.parents[1] / "pack/ports/velocity4/client-config" / KEY_PRESET
SHADER_PACK = Path("shaderpacks/ComplementaryReimagined_r5.10.1.zip")
SHADER_SHA256 = "f40440916515ce17ce51f86a974b3fcbf40b29a776138ab2d31d3a2a6cc5a928"
LEGACY_GLASS_PACK = Path("svo-assets/fusion-connected-glass-1.0.1.zip")
MANUAL_GLASS_PACK = Path("resourcepacks/Fusion Connected Glass v1.0.1 for Minecraft 1.20-1.21.8.zip")
GLASS_SHA256 = "4abf82c1c0f10cd55942312f9a0ada0955afa2d3a94b98ce0ddcb7f4e4e87781"
with (ROOT / "src/main/resources/META-INF/neoforge.mods.toml").open("rb") as file:
    ENTRY = f"svoentry-{tomllib.load(file)['mods'][0]['version']}-1.21.1-neoforge.jar"


def check_layout(work, existing):
    controls = (work / KEY_PRESET).read_text("utf-8").splitlines()
    expected = {"key_" + k: v for k, v in
                (s.split("=", 1) for s in controls if s.startswith(("key.", "iris.", "patpat.")))}
    assert expected["key_key.svocraft.map"] == "key.keyboard.m"
    assert expected["key_key.mute_microphone"] == "key.keyboard.j"
    assert expected["key_key.push_to_talk"] == "key.keyboard.caps.lock"
    assert expected["key_key.voice_chat"] == "key.keyboard.f6"
    assert expected["key_key.svovoice.radio"] == "key.keyboard.v"
    assert expected["key_key.svovoice.channel"] == "key.keyboard.o"
    for path in (work / "mods").glob("svovoice-*.jar"):
        with ZipFile(path) as jar:
            if "ru/lavafrai/svocraft/voice/client/VoiceKeys.class" in jar.namelist():
                break
    else:
        expected.pop("key_key.svovoice.radio")
        expected.pop("key_key.svovoice.channel")
    assert expected["key_key.superbwarfare.fire_mode"] == expected["key_key.tacz.fire_select.desc"] == "key.keyboard.n"
    assert expected["key_key.playerlist"] == expected["key_key.skyfront.drone_arm"] == "key.keyboard.tab"
    assert expected["key_key.superbwarfare.breath"] == expected["key_key.taczadditions.hold_breath"] == "key.keyboard.left.control"
    assert expected["key_key.superbwarfare.edit_mode"] == expected["key_key.tacz.refit.desc"] == "key.keyboard.z"
    assert expected["key_key.superbwarfare.melee"] == expected["key_key.tacz.melee.desc"] == "key.keyboard.g"
    assert expected["key_key.superbwarfare.interact"] == expected["key_key.tacz.interact.desc"] == "key.keyboard.b"
    assert expected["key_key.superbwarfare.release_decoy"] == expected["key_key.tacz.zoom.desc"] == "key.keyboard.x"
    assert expected["key_key.superbwarfare.vehicle_seek"] == "key.keyboard.k"
    assert expected["key_key.superbwarfare.dismount"] == "key.keyboard.left.alt"
    assert expected["key_key.taczadditions.toggle_laser"] == "key.keyboard.l"
    # SvoEntry applies only registered actions. The preset can ship before the launcher attachment.
    shot = "key_key.tacz_extras.underbarrel"
    for mod in (work / "mods").glob("tacz_extras*.jar"):
        with ZipFile(mod) as jar:
            if any(name.endswith("/UnderbarrelClient.class") for name in jar.namelist()):
                assert expected[shot] == "key.mouse.left:ALT"
                break
    else:
        expected.pop(shot, None)
    for action in ("voice_chat_adjust_volumes", "advancements", "tacz.unload.desc", "superbwarfare.unload",
                   "superbwarfare.active_thermal_imaging", "superbwarfare.sensitivity_reduce",
                   "superbwarfare.sensitivity_increase"):
        assert expected["key_key." + action] == "key.keyboard.unknown", action
    actual = dict(s.split(":", 1) for s in (work / "options.txt").read_text("utf-8").splitlines() if ":" in s)
    if existing:
        # A returning player may change any key, including restoring a vanilla binding.
        has_launcher = shot in expected
        expected = {"key_key.svocraft.map": "key.keyboard.o", "key_key.push_to_talk": "key.keyboard.k",
                    "key_key.mute_microphone": "key.keyboard.m", "key_key.voice_chat": "key.keyboard.unknown",
                    "key_key.superbwarfare.fire_mode": "key.keyboard.unknown", "key_key.chat": "key.keyboard.t",
                    "key_key.superbwarfare.active_thermal_imaging": "key.keyboard.n",
                    "key_key.superbwarfare.dismount": "key.keyboard.f10",
                    "key_key.voice_chat_adjust_volumes": "key.keyboard.v:ALT",
                    "key_key.tacz.zoom.desc": "key.keyboard.b",
                    "key_key.tacz.refit.desc": "key.keyboard.g:ALT"}
        if has_launcher:
            expected[shot] = "key.keyboard.i"
    for action, value in expected.items():
        assert actual.get(action) == value, (action, actual.get(action), value)
    if existing:
        # Reset targets the offered preset; ordinary updates preserve even former defaults.
        shipped = dict(s.split("=", 1) for s in controls if "=" in s and not s.startswith("#"))
        history = (work / KEY_HISTORY).read_text("utf-8").splitlines()
        assert f"key.svocraft.map={shipped['key.svocraft.map']}" in history
    assert float(actual.get("soundCategory_music", "0.05" if not existing else "nan")) == (0.42 if existing else 0.05)
    assert float(actual["soundCategory_master"]) == 0.0
    tacz = tomllib.loads((work / "config/tacz-client.toml").read_text("utf-8"))
    assert tacz["key"]["HoldToCrawl"] is existing
    print(f"ENTRY PASS {len(expected)} bindings and volume levels, existing layout={existing}")


def run(profile, quick, scale, lang, skin_profiles=None, authlib_injector=None, extras=False, panorama=None,
        check_shader=False, check_glass=False, existing_layout=False, local_shader=None, legacy_glass=None):
    work = Path(tempfile.mkdtemp(prefix="entry-", dir=BUILD))
    print("Work", work, flush=True)
    glass_test = check_glass or legacy_glass is not None
    with ZipFile(profile) as z:
        if glass_test:
            for path in (LEGACY_GLASS_PACK, MANUAL_GLASS_PACK):
                assert path.as_posix() not in z.namelist(), f"The clean profile includes {path}"
        for name in z.namelist():
            if name.startswith(("mods/", "config/", "kubejs/", "shaderpacks/", "svo-profile/")) and not name.startswith(("mods/svoentry-", "mods/svoshop-")):
                assert (work / name).resolve().is_relative_to(work)
                z.extract(name, work)
    shader = work / SHADER_PACK
    if check_shader or local_shader is not None:
        assert not shader.exists(), "The clean profile includes Complementary"
        assert not (work / "svo-profile/launcher-assets.json").exists(), "The profile includes the old shader manifest"
    if local_shader is not None:
        shader.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(local_shader, shader)
        assert hashlib.sha256(shader.read_bytes()).hexdigest() == SHADER_SHA256, "Expected the original Complementary ZIP"
    glass = work / LEGACY_GLASS_PACK
    if legacy_glass is not None:
        glass.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(legacy_glass, glass)
        assert hashlib.sha256(glass.read_bytes()).hexdigest() == GLASS_SHA256, "Expected the original Fusion Connected Glass ZIP"
    if not (work / KEY_PRESET).is_file():
        (work / KEY_PRESET).parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(KEY_PRESET_SOURCE, work / KEY_PRESET)
    for name in (ENTRY, "entry-probe.jar"):
        shutil.copyfile(BUILD / name, work / "mods" / name)
    if panorama:
        # Add a preview to the disposable copy only. Do not edit the release or player's packs.
        with ZipFile(work / "mods" / "entry-probe.jar", "a") as z:
            for i in range(6):
                name = f"panorama_{i}.png"
                z.write(panorama / name, "assets/minecraft/textures/gui/title/background/" + name)
    import sys
    sys.path.insert(0, str(SUITE))
    from mod_artifacts import mod_jar
    shutil.copy2(mod_jar("svoshop"), work / "mods")
    demo = SUITE / "build/demo-bounds"
    args = (demo / "launch.args").read_text("ascii").splitlines()
    assert '"--demo"' in args and args[args.index('"--accessToken"') + 1] == '"0"'
    args[args.index('"--gameDir"') + 1] = f'"{work.as_posix()}"'
    args = [s for s in args if "svo.suite.test" not in s]
    if extras:
        args.insert(0, '"-Dsvo.probe.extras=true"')
    if skin_profiles:
        # Use a pristine texture cache. No changes to the user's launcher/Prism assets.
        assets_arg = args.index('"--assetsDir"') + 1
        assets = Path(args[assets_arg].strip('"'))
        idx = args[args.index('"--assetIndex"') + 1].strip('"')
        data = assets / "indexes" / (idx + ".json")
        dest = work / "assets"
        (dest / "indexes").mkdir(parents=True)
        shutil.copy2(data, dest / "indexes")
        for obj in json.loads(data.read_bytes())["objects"].values():
            path = Path("objects") / obj["hash"][:2] / obj["hash"]
            if not (dest / path).exists():
                (dest / path).parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(assets / path, dest / path)
        args[assets_arg] = f'"{dest.as_posix()}"'
        endpoint = "https://launcher.svocraft.xyz/api/v1/integrations/authlib/minecraft"
        args.insert(0, f'"-javaagent:{authlib_injector.resolve(strict=True).as_posix()}={endpoint}"')
        shutil.copyfile(skin_profiles, work / "skin-profiles.txt")
    if quick == "single":
        args += ['"--quickPlaySingleplayer"', '"NotAWorld"']
    if quick == "multi":
        args += ['"--quickPlayMultiplayer"', '"obsolete.invalid:12345"']
    expected_scale = 2 if scale is None else scale
    args.insert(0, f'"-Dsvo.probe.guiScale={expected_scale}"')
    (work / "launch.args").write_text("\n".join(args), "utf-8")
    scale_line = "" if scale is None else f"guiScale:{scale}\n"
    (work / "options.txt").write_text(f"""version:3955
lang:{lang}
{scale_line}onboardAccessibility:true
tutorialStep:movement
joinedFirstServer:false
hideBundleTutorial:false
pauseOnLostFocus:false
soundCategory_master:0.0
maxFps:60
enableVsync:false
""", "ascii")
    if existing_layout:
        with (work / "options.txt").open("a", encoding="ascii") as options:
            options.write("""key_key.svocraft.map:key.keyboard.o
key_key.push_to_talk:key.keyboard.k
key_key.mute_microphone:key.keyboard.m
key_key.voice_chat:key.keyboard.unknown
key_key.voice_chat_adjust_volumes:key.keyboard.v:ALT
key_key.tacz_extras.underbarrel:key.keyboard.i
key_key.tacz.zoom.desc:key.keyboard.b
key_key.tacz.refit.desc:key.keyboard.g:ALT
key_key.superbwarfare.dismount:key.keyboard.f10
key_key.superb_extras.javelin_mode:key.keyboard.x
key_key.superbwarfare.fire_mode:key.keyboard.unknown
key_key.superbwarfare.active_thermal_imaging:key.keyboard.n
key_key.chat:key.keyboard.t
soundCategory_music:0.42
""")
        # Simulate the launcher delivering a revised preset.
        shipped = work / KEY_PRESET
        shipped.write_text(shipped.read_text("utf-8").replace("key.chat=key.keyboard.t", "key.chat=key.keyboard.y"), "utf-8")
        history = work / KEY_HISTORY
        history.parent.mkdir(parents=True, exist_ok=True)
        history.write_text("""key.svocraft.map=key.keyboard.m
key.push_to_talk=key.keyboard.caps.lock
key.mute_microphone=key.keyboard.j
key.voice_chat=key.keyboard.i
key.voice_chat_adjust_volumes=key.keyboard.v:ALT
key.tacz.zoom.desc=key.keyboard.b
key.tacz.refit.desc=key.keyboard.t:ALT
key.superbwarfare.dismount=key.keyboard.left.alt
key.chat=key.keyboard.t
tacz.HoldToCrawl=false
""", "ascii")
        tacz = work / "config/tacz-client.toml"
        config = tacz.read_text("utf-8") if tacz.exists() else "[key]\nHoldToCrawl=true\n"
        tacz.write_text(re.sub(r"(?m)^(\s*HoldToCrawl\s*=\s*)(?:true|false)", r"\g<1>true", config), "utf-8")
    log = work / "client.out"
    with log.open("wb") as stream:
        # Sodium's Windows NVIDIA workaround needs room in the native command line.
        result = sp.run(["java", "@" + str(work / "launch.args")], cwd=work, stdout=stream, stderr=sp.STDOUT,
                        creationflags=getattr(sp, "CREATE_NO_WINDOW", 0), timeout=210)
    data = log.read_text("utf-8", errors="replace")
    print("\n".join(line for line in data.splitlines() if "ENTRY " in line)[-1300:])
    driver_error = any("/ERROR]" in line and "Sodium-NvidiaWorkarounds/" in line for line in data.splitlines())
    if result.returncode or "ENTRY DONE" not in data or "ENTRY FAIL" in data or driver_error:
        raise RuntimeError(f"Check {log}")
    assert f"ENTRY PASS GUI scale {expected_scale} " in data
    assert f"guiScale:{expected_scale}" in (work / "options.txt").read_text("utf-8").splitlines()
    check_layout(work, existing_layout)
    if check_shader or local_shader is not None:
        assert "shaderPack=" in (work / "config/iris.properties").read_text("utf-8").splitlines()
        assert "Shaders are disabled" in data
        if local_shader is None:
            assert not shader.exists(), "Minecraft installed Complementary in a clean profile"
            print("ENTRY PASS clean profile runs without Complementary")
        else:
            assert hashlib.sha256(shader.read_bytes()).hexdigest() == SHADER_SHA256
            print("ENTRY PASS manually installed Complementary ZIP preserved")
    if glass_test:
        assert re.search(r"(?m)^\s+Fusion [^\n]+ \(fusion\)$", data), "The test profile must load Fusion"
        glass_loaded = any("Reloading ResourceManager:" in line and "svocraft:connected_glass" in line
                           for line in data.splitlines())
        if legacy_glass is None:
            assert not glass_loaded, "The clean profile loaded the old Fusion Connected Glass pack"
            assert not glass.exists(), "Minecraft installed Fusion Connected Glass in a clean profile"
            assert not (work / MANUAL_GLASS_PACK).exists()
            print("ENTRY PASS clean profile runs without Fusion Connected Glass")
        else:
            assert glass_loaded, "Minecraft did not load the legacy Fusion Connected Glass ZIP"
            assert hashlib.sha256(glass.read_bytes()).hexdigest() == GLASS_SHA256
            print("ENTRY PASS legacy Fusion Connected Glass ZIP loaded and preserved")
    if not panorama:
        with ZipFile(work / "mods" / ENTRY) as jar:
            faces = [jar.read(f"assets/minecraft/textures/gui/title/background/panorama_{i}.png") for i in range(6)]
            assert len(set(faces)) == 6 and all(f.startswith(b"\x89PNG\r\n\x1a\n") for f in faces)
            assert all(f[16:24] == (1024).to_bytes(4, "big") * 2 for f in faces)
            assert not any(n.lower().endswith(".zip") for n in jar.namelist())
    shots = ["lost", "connecting", "cancel"] + (["skins"] if skin_profiles else []) + (["voice", "borderless"] if extras else [])
    if not extras and not skin_profiles:
        shots.append("loading")
    for name in shots:
        path = work / "screenshots" / (name + ".png")
        assert path.stat().st_size > 1000


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profile", type=Path, help="Local clean profile ZIP with mods and no credentials")
    parser.add_argument("--quick", choices=("single", "multi", "none"), default="none")
    parser.add_argument("--scale", type=int, help="Preselect a saved GUI scale (0 is Auto). Omit to test the profile default.")
    parser.add_argument("--lang", default="ru_ru")
    parser.add_argument("--extras", action="store_true", help="Test SvoVoice controls and borderless fullscreen")
    parser.add_argument("--existing-layout", action="store_true", help="Preserve remapped keys and personal music volume")
    parser.add_argument("--panorama", type=Path, help="Preview a directory with six Minecraft panorama faces in this test only")
    glass_test = parser.add_mutually_exclusive_group()
    glass_test.add_argument("--check-glass", action="store_true", help="Check that a clean profile starts without Fusion Connected Glass")
    glass_test.add_argument("--legacy-glass", type=Path, help="Check loading and preservation of a local Fusion Connected Glass ZIP")
    shader_test = parser.add_mutually_exclusive_group()
    shader_test.add_argument("--check-shader", action="store_true", help="Check that a clean profile starts without Complementary")
    shader_test.add_argument("--local-shader", type=Path, help="Check preservation of a local Complementary ZIP")
    parser.add_argument("--skin-profiles", type=Path, help="File of public player UUIDs, one per line")
    parser.add_argument("--authlib-injector", type=Path, help="Official launcher injector for skin checks")
    a = parser.parse_args()
    if bool(a.skin_profiles) != bool(a.authlib_injector):
        parser.error("--skin-profiles and --authlib-injector must be supplied together")
    run(a.profile.resolve(), a.quick, a.scale, a.lang, a.skin_profiles, a.authlib_injector, a.extras,
        a.panorama, a.check_shader, a.check_glass, a.existing_layout, a.local_shader, a.legacy_glass)
