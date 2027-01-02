"""Build the Flashback FPV compatibility mod with JDK 21 (no PowerShell required)."""
from __future__ import annotations

import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parent
VERSION = "1.0.0"
DEFAULT_INTERMEDIARY = Path(os.environ.get("USERPROFILE", "")) / ".gradle/caches/fabric-loom/minecraftMaven/net/minecraft/minecraft-merged-intermediary/1.21.1-loom.mappings.1_21_1.layered+hash.40359-v2/minecraft-merged-intermediary-1.21.1-loom.mappings.1_21_1.layered+hash.40359-v2.jar"


def parse_arguments() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--libraries", type=Path, default=Path(os.environ.get("APPDATA", "")) / "PrismLauncher/libraries")
    parser.add_argument("--mods", type=Path, default=Path(os.environ.get("APPDATA", "")) / "PrismLauncher/instances/1.21.1/minecraft/mods")
    parser.add_argument("--intermediary", type=Path, default=DEFAULT_INTERMEDIARY)
    parser.add_argument("--output", type=Path, default=ROOT / "build" / f"svocraft-fpvfix-{VERSION}-1.21.1-neoforge.jar")
    return parser.parse_args()


def main() -> None:
    args = parse_arguments()
    if not args.libraries.is_dir():
        raise SystemExit(f"Libraries directory not found: {args.libraries}")
    if not args.mods.is_dir():
        raise SystemExit(f"Mods directory not found: {args.mods}")

    build = ROOT / "build"
    classes = build / "classes"
    nested_lib = build / "libs"
    for directory in (classes, nested_lib):
        directory.mkdir(parents=True, exist_ok=True)
    for path in sorted(classes.rglob("*"), reverse=True):
        if path.is_file():
            path.unlink()
        elif path.is_dir():
            path.rmdir()

    jars = list(args.libraries.rglob("*.jar"))
    jars.extend(path for path in args.mods.glob("*.jar") if not path.name.startswith("svocraft-fpvfix-"))
    tacz = next(args.mods.glob("tacz-neoforge-*.jar"), None)
    if tacz is None:
        raise SystemExit(f"TaCZ jar not found in {args.mods}")
    with zipfile.ZipFile(tacz) as archive:
        nested_name = next(
            (name for name in archive.namelist() if name.endswith(".jar") and "simplebedrockmodel-" in name),
            None,
        )
        if nested_name is None:
            raise SystemExit(f"Nested SimpleBedrockModel jar not found in {tacz}")
        nested = nested_lib / Path(nested_name).name
        nested.write_bytes(archive.read(nested_name))
        jars.append(nested)
    if args.intermediary.is_file():
        jars.append(args.intermediary)
    else:
        print(f"WARNING: intermediary Minecraft jar not found: {args.intermediary}")

    # Preserve order while removing duplicates.
    jars = list(dict.fromkeys(path.resolve() for path in jars))
    sources = sorted((ROOT / "src/main/java").rglob("*.java"))
    # All extension sources are production sources; TEMP test hooks are never included.
    argfile = build / "javac.args"
    arguments = [
        "-proc:none", "--release", "21", "-encoding", "UTF-8",
        "-classpath", ";".join(path.as_posix() for path in jars),
        "-d", classes.as_posix(),
        *(path.as_posix() for path in sources),
    ]
    argfile.write_text("\n".join(subprocess.list2cmdline([argument]) for argument in arguments) + "\n", encoding="utf-8")
    print(f"Compiling {len(sources)} sources with {len(jars)} jars")
    subprocess.run(["javac", "@" + str(argfile)], check=True)

    entries: dict[str, bytes] = {}
    for path in sorted(classes.rglob("*.class")):
        entries[path.relative_to(classes).as_posix()] = path.read_bytes()
    resources = ROOT / "src/main/resources"
    for path in sorted(resources.rglob("*")):
        if path.is_file():
            entries[path.relative_to(resources).as_posix()] = path.read_bytes()
    license_file = ROOT / "LICENSE"
    if license_file.is_file():
        entries["META-INF/LICENSE"] = license_file.read_bytes()

    args.output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.output, "w") as archive:
        for name, data in sorted(entries.items()):
            info = zipfile.ZipInfo(name, date_time=(2027, 1, 1, 0, 0, 0))
            info.create_system = 3
            info.external_attr = 0o644 << 16
            info.compress_type = zipfile.ZIP_DEFLATED
            archive.writestr(info, data)
    digest = hashlib.sha256(args.output.read_bytes()).hexdigest()
    print(args.output)
    print(f"{args.output.stat().st_size} bytes")
    print(f"sha256 {digest}")


if __name__ == "__main__":
    main()
