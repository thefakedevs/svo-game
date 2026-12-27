"""Build four KubeJS data overrides for MCSP 1.0.10 on Superb Warfare 0.8.9.2."""
from pathlib import Path
import argparse
import hashlib
import json
import re
import zipfile

MCSP_SHA256 = "9e2146996cfcbdb7f8f4210d4abd93f3d76b2a45999905ed865e60c7648dd2dd"
VEHICLES = {"m1a2", "m1a2_sand", "m1a2_sep", "m1a2_sep_sand"}
FIELD = re.compile(rb'("Part"\s*:\s*)"WeaponStationBarrel"')


def build(jar, profile):
    if hashlib.sha256(jar.read_bytes()).hexdigest() != MCSP_SHA256:
        raise ValueError("This override only supports the original CurseForge file 8556485")
    changes = {}
    with zipfile.ZipFile(jar) as archive:
        for path in archive.namelist():
            if not re.fullmatch(r"data/mcsp/sbw/vehicles/[a-z_0-9]+\.json", path):
                continue
            original = archive.read(path)
            edited, count = FIELD.subn(rb'\1"Turret"', original)
            if count == 0:
                continue
            if count != 1 or Path(path).stem not in VEHICLES:
                raise ValueError(f"Unexpected hitbox layout: {path}")
            json.loads(edited)
            changes[profile / "kubejs" / path] = edited
    if {p.stem for p in changes} != VEHICLES:
        raise ValueError("Unexpected MCSP vehicle set")
    for path, data in changes.items():
        if not path.resolve().is_relative_to(profile.resolve()):
            raise ValueError(f"Not inside target profile: {path}")
        if path.exists() and path.read_bytes() != data:
            raise FileExistsError(f"Refusing to overwrite {path}")
    for path, data in changes.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        if not path.exists():
            with path.open("xb") as output:
                output.write(data)
        print(path)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path)
    parser.add_argument("profile", type=Path)
    args = parser.parse_args()
    build(args.jar, args.profile)
