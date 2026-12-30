"""Verify and package this checkout's local match builds. Never writes to a deployment directory."""
from hashlib import sha256
import json
from pathlib import Path
import sys
import tempfile
import tomllib
from zipfile import ZipFile, ZIP_DEFLATED

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root))
from mod_artifacts import modules, mod_jar, mod_version, prepare_jar, proxy_jar, proxy_version

build = root / "build" / "velocity4"
examples = root / "docs" / "matches"


def check(ok, path):
    if not ok:
        raise ValueError(f"Missing, mismatched or invalid artifact: {path}")


def inspect_jar(path, module):
    with ZipFile(path) as archive:
        check(archive.testzip() is None, path)
        if module in modules:
            metadata = tomllib.loads(archive.read("META-INF/neoforge.mods.toml").decode())
            mod, = metadata["mods"]
            check(mod["modId"] == module and mod["version"] == mod_version(module) == proxy_version, path)
        elif module == "proxy":
            check(json.loads(archive.read("velocity-plugin.json"))["version"] == proxy_version, path)
            check("ru/lavafrai/svogame/velocity/command/RosterListKt.class" in archive.namelist(), path)
        markers = {
            "proxy": ("velocity/match/MatchCoordinator", "velocity/match/PictureChannel", "shared/pictures/PictureWire"),
            "game": ("startup/SaveMapKt",),
            "svocraft": ("gameMod/shared/modes/ModeRulesKt", "gameMod/common/network/PicturePacket",
                         "gameMod/common/client/lobby/PresetArtClient", "gameMod/common/client/lobby/render/PresetCardTexture"),
            "svoruntime": ("shared/models/match/LobbyRequest", "shared/pictures/PictureWire", "shared/pictures/MotionFrames"),
        }
        names = set(archive.namelist())
        for marker in markers.get(module, ()):
            check(f"ru/lavafrai/svogame/{marker}.class" in names, f"{path}: {marker}")
    return path.read_bytes()


def collect():
    files = {f"mods/{mod_jar(mod).name}": inspect_jar(mod_jar(mod), mod) for mod in modules}
    files[f"proxy/{proxy_jar}"] = inspect_jar(build / proxy_jar, "proxy")
    files[f"game/{prepare_jar}"] = inspect_jar(build / prepare_jar, "game")
    for tool in ("lobby_request.py", "analyze_match_balance.py"):
        files[f"tools/{tool}"] = (root / "test" / tool).read_bytes()
    for name in ("README.md", "SETTINGS.md", "LOBBY.md", "BALANCE.md"):
        content = (examples / name).read_text("utf-8")
        content = content.replace("](presets/", "](examples/proxy/presets/")
        content = content.replace("](svo-velocity-config.json)", "](examples/proxy/svo-velocity-config.json)")
        content = content.replace("](svo_game_config.json)", "](examples/game/svo_game_config.json)")
        files[name] = content.encode()
    proxy = (examples / "svo-velocity-config.json").read_bytes()
    game = (examples / "svo_game_config.json").read_bytes()
    config = json.loads(proxy)
    check(config["backendToken"] == "REPLACE_ME", "example backend token")
    balance = config["balance"]
    check(isinstance(balance["shuffleBetweenMatches"], bool) and
          type(balance["reconnectGraceSeconds"]) is int and balance["reconnectGraceSeconds"] >= 0, "example balance")
    check(json.loads(game)["testMode"] is False, "game example")
    files["examples/proxy/svo-velocity-config.json"] = proxy
    files["examples/game/svo_game_config.json"] = game
    ids = config["voting"]["presets"]
    check(len(ids) == len(set(ids)) and ids, "voting.presets")
    for key in ids:
        path = examples / "presets" / f"{key}.json"
        check(path.parent == examples / "presets" and not path.is_symlink(), path)
        preset = json.loads(path.read_bytes())
        check(preset["mode"] in ("trigger", "ctf") and preset["teams"] > 0 and preset["map"], path)
        files[f"examples/proxy/presets/{path.name}"] = path.read_bytes()
        for image, maximum in ((preset.get("image"), 2), ((preset.get("hover") or {}).get("file"), 4)):
            if not image:
                continue
            directory = examples / "presets" / "images"
            file = directory / image
            check(file.name == image and file.parent == directory and not directory.is_symlink() and
                  not file.is_symlink() and file.is_file() and 0 < file.stat().st_size <= maximum * 1024**2, file)
            files[f"examples/proxy/presets/images/{image}"] = file.read_bytes()
    return files


def main():
    files = collect()
    output = build / f"svo-matches-{proxy_version}.zip"
    files["SHA256SUMS"] = "".join(f"{sha256(data).hexdigest()}  {name}\n"
                                   for name, data in sorted(files.items())).encode()
    with tempfile.TemporaryDirectory(dir=build) as temp:
        target = Path(temp) / output.name
        with ZipFile(target, "w", compression=ZIP_DEFLATED) as archive:
            for name, data in sorted(files.items()):
                archive.writestr(name, data)
        with ZipFile(target) as archive:
            check(set(archive.namelist()) == files.keys() and archive.testzip() is None, target)
            for name, data in files.items():
                check(archive.read(name) == data, name)
        checksum = f"{sha256(target.read_bytes()).hexdigest()}  {output.name}\n"
        target.replace(output)
        output.with_suffix(".sha256").write_text(checksum, encoding="utf-8", newline="\n")
    print(f"Verified {len(files)} entries in {output}")
    print(checksum.strip())


if __name__ == "__main__":
    main()
