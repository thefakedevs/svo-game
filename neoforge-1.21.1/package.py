"""Bundle the compiled suite. Only Runtime embeds third-party JVM libraries."""
import sys
import zipfile
from pathlib import Path
from mod_artifacts import mod_jar

root = Path(__file__).resolve().parent
build = root / "build"
part, mod_id = sys.argv[1:]
src = root / ("test" if part == "probe" else part)
output = build / "suite-probe.jar" if part == "probe" else mod_jar(mod_id)
entries = {}

for folder in (build / part, src / "src/main/resources"):
    for path in sorted(folder.rglob("*")):
        if path.is_file() and path.name not in (".compiled", "mods.toml", "desktop.ini"):
            entries[path.relative_to(folder).as_posix()] = path.read_bytes()
if (src / "LICENSE").is_file():
    entries["META-INF/LICENSE"] = (src / "LICENSE").read_bytes()
if part == "runtime":
    for lib in sorted((build / "deps/runtime").glob("*.jar")):
        with zipfile.ZipFile(lib) as archive:
            for path in archive.namelist():
                if path.endswith("/") or path.startswith("META-INF/versions/") or path.endswith("module-info.class"):
                    continue
                if path.startswith("META-INF/") and not (path.endswith(".kotlin_module") or path.startswith("META-INF/services/")):
                    if "LICENSE" in path or "NOTICE" in path:
                        entries[f"META-INF/licenses/{lib.stem}/{Path(path).name}"] = archive.read(path)
                    continue
                data = archive.read(path)
                if path.startswith("META-INF/services/"):
                    data = entries.get(path, b"") + data.rstrip() + b"\n"
                elif path in entries and entries[path] != data:
                    raise ValueError(f"Different library resources collide: {lib} {path}")
                entries[path] = data
assert "META-INF/neoforge.mods.toml" in entries
with zipfile.ZipFile(output, "w") as archive:
    for path in sorted(entries):
        archive.writestr(zipfile.ZipInfo(path), entries[path], compress_type=zipfile.ZIP_DEFLATED)
print(output)
