"""Read-only comparison of an installed SVO client with a known release. No network or player data."""
import argparse
from hashlib import file_digest
from pathlib import Path
import re

DEFAULT = Path(__file__).resolve().parents[3] / "pack/ports/velocity4/client-1.21.1.sha256"


def check(game_directory, manifest):
    expected = {}
    for line in manifest.read_text("utf-8").splitlines():
        match = re.fullmatch(r"([a-f0-9]{64})  mods/([^/\\]+[.]jar)", line)
        if not match or match[2].casefold() in expected:
            raise ValueError(f"Invalid or duplicate manifest entry: {line!r}")
        expected[match[2].casefold()] = (match[2], match[1])
    if not expected:
        raise ValueError("Empty manifest")
    root = (game_directory / "mods").resolve(strict=True)
    found = {}
    for path in root.iterdir():
        if path.suffix.casefold() != ".jar":
            continue
        key = path.name.casefold()
        if path.is_symlink() or not path.is_file() or key in found:
            raise ValueError(f"Unexpected mod path: {path.name}")
        with path.open("rb") as file:
            found[key] = (path.name, file_digest(file, "sha256").hexdigest())
    errors = 0
    for key in sorted(found.keys() | expected.keys()):
        if key not in found:
            print("Missing", expected[key][0])
        elif key not in expected:
            print("Extra", found[key][0])
        elif found[key][1] != expected[key][1]:
            print("Changed", found[key][0])
        else:
            continue
        errors += 1
    if errors:
        raise SystemExit(f"{errors} discrepancies, no files changed")
    print(f"PASS {len(found)} client JARs, all SHA-256 digests match")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("game_directory", type=Path, help="Client directory containing mods/")
    parser.add_argument("--manifest", type=Path, default=DEFAULT)
    args = parser.parse_args()
    check(args.game_directory, args.manifest)
