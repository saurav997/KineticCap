"""Zip blender/kineticcap_mocap into blender/kineticcap_mocap_addon.zip."""
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parents[1]
src = root / "blender" / "kineticcap_mocap"
dest = root / "blender" / "kineticcap_mocap_addon.zip"
with zipfile.ZipFile(dest, "w", zipfile.ZIP_DEFLATED) as archive:
    for path in src.rglob("*"):
        if path.is_file():
            archive.write(path, Path("kineticcap_mocap") / path.relative_to(src))
print(dest)
