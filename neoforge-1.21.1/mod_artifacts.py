"""Resolve the current artifact of each module independently for packaging and tests."""
import json
from pathlib import Path
import tomllib

root = Path(__file__).resolve().parent
modules = {"svocraft": "game", "svoruntime": "runtime", "svoshop": "shop", "metrics": "metrics"}
proxy_version = json.loads((root / "proxy/src/main/resources/velocity-plugin.json").read_text("utf-8"))["version"]
prepare_jar = f"svo-prepare-map-{proxy_version}.jar"
proxy_jar = f"svo-velocity-plugin-{proxy_version}.jar"


def mod_version(name):
    metadata = root / modules[name] / "src/main/resources/META-INF/neoforge.mods.toml"
    mod, = tomllib.loads(metadata.read_text("utf-8"))["mods"]
    if mod["modId"] != name:
        raise ValueError(f"{metadata} does not describe {name}")
    return mod["version"]


def mod_jar(name):
    return root / "build" / f"{name}-{mod_version(name)}-1.21.1-neoforge.jar"


if __name__ == "__main__":
    print(json.dumps({mod: str(mod_jar(mod)) for mod in modules}))
