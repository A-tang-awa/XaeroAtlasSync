"""Build, check and collect the release jars using the repository's Gradle wrapper."""

import hashlib
import json
import os
import re
import shutil
import subprocess
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WRAPPER = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
MATRIX = json.loads((ROOT / "versions.json").read_bytes())
VERSION = re.search(r"^modVersion=([^\s]+)", (ROOT / "gradle.properties").read_text(), re.M)[1]


def verify_jar(path, mc):
    """Reject a misplaced, incomplete or incorrectly targeted build."""
    with zipfile.ZipFile(path) as jar:
        if jar.testzip():
            raise ValueError(f"Corrupt archive: {path.name}")
        meta = json.loads(jar.read("fabric.mod.json"))
        if meta["id"] != "xaero_atlas_sync" or meta["depends"]["minecraft"] != mc:
            raise ValueError(f"Wrong Minecraft version in {path.name}")
        if meta["version"] != VERSION + "+mc" + mc:
            raise ValueError(f"Wrong mod version in {path.name}")
        expected_major = MATRIX[mc]["java"] + 44
        for entry in jar.namelist():
            if entry.endswith(".jar") or (entry.endswith(".class") and not entry.startswith("dev/atang/atlas/")):
                raise ValueError(f"Unexpected bundled dependency: {entry}")
            if entry.endswith(".class") and int.from_bytes(jar.read(entry)[6:8], "big") != expected_major:
                raise ValueError(f"Wrong Java target: {entry}")
        for name in ["AtlasMod", "Transport", "client/AtlasClient", "client/SyncScreen",
                     "client/MapSyncButton", "server/Index", "mixin/WorldMapMixin", "mixin/MinimapMixin"]:
            jar.getinfo("dev/atang/atlas/" + name + ".class")
        jar.getinfo(meta["icon"])
        sprite = jar.read("assets/xaero_atlas_sync/textures/gui/sync.png")
        if sprite[:8] != b"\x89PNG\r\n\x1a\n" or sprite[16:24] != (256).to_bytes(4, "big") * 2:
            raise ValueError(f"Invalid Xaero toolbar texture: {path.name}")
        lang = "assets/xaero_atlas_sync/lang/"
        if json.loads(jar.read(lang + "zh_cn.json")).keys() != json.loads(jar.read(lang + "en_us.json")).keys():
            raise ValueError(f"Language key mismatch: {path.name}")


def build_all():
    jars = []
    for mc in MATRIX:
        print(f"Building Minecraft {mc}", flush=True)
        subprocess.run([str(WRAPPER), "-Pmc=" + mc, "build", "--console=plain"], cwd=ROOT, check=True)
        path = ROOT / "build" / mc / "libs" / f"XaeroAtlasSync-{VERSION}+mc{mc}.jar"
        verify_jar(path, mc)
        jars.append(path)
        print(f"Verified {mc}", flush=True)
    output = ROOT / "dist" / VERSION
    output.mkdir(parents=True, exist_ok=True)
    sums = []
    for source in jars:
        dest = output / source.name
        shutil.copyfile(source, dest)
        sums.append(f"{hashlib.sha256(dest.read_bytes()).hexdigest()}  {source.name}\n")
    (output / "SHA256SUMS.txt").write_bytes("".join(sums).encode("ascii"))
    print(f"Collected {len(jars)} verified jars in {output}")


if __name__ == "__main__":
    build_all()
