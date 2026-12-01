#!/usr/bin/env python3
"""Одноразовая атомарная замена AAR и версии Media3 из проверенного CI-артефакта."""
import hashlib
import pathlib
import shutil
import sys
import zipfile

root = pathlib.Path(__file__).resolve().parents[1]
src = pathlib.Path(sys.argv[1]).resolve()
dest = root / "app/libs"
names = ("lib-decoder-ffmpeg-release.aar", "lib-decoder-av1-release.aar")
notices = ("LICENSE-media3", "LICENSE-ffmpeg", "LICENSE-dav1d", "LICENSE-cpu-features")
expected = {
    "media3": "8c6678b657ede1e7883fc164ef73ed483c7796c3",
    "media3_version": "1.11.1",
    "ffmpeg": "c41ff724ede7da657762d61097e26fac296c53bf",
    "dav1d": "42b2b24fb8819f1ed3643aa9cf2a62f03868e3aa",
    "cpu_features": "d3b2440fcfc25fe8e6d0d4a85f06d68e98312f5b",
    "ndk": "28.2.13676358",
    "codecs": "vorbis opus flac alac pcm_mulaw pcm_alaw mp3 amrnb amrwb aac ac3 eac3 dca mlp truehd",
}
manifest = dict(line.split("=", 1) for line in (src / "sources.txt").read_text().splitlines())
if manifest != expected:
    raise SystemExit("Native source manifest differs from the verified configuration")
hashes = dict((line.split()[1].removeprefix("./"), line.split()[0])
              for line in (src / "SHA256SUMS").read_text().splitlines())
if set(hashes) != set(names):
    raise SystemExit("Unexpected native AAR checksum list")
for name, lib in zip(names, ("libffmpegJNI.so", "libdav1dJNI.so")):
    p = src / name
    if hashlib.sha256(p.read_bytes()).hexdigest() != hashes[name]:
        raise SystemExit(f"Checksum mismatch: {name}")
    if p.read_bytes() == (dest / name).read_bytes():
        raise SystemExit(f"Inherited AAR was not replaced: {name}")
    with zipfile.ZipFile(p) as aar:
        if aar.testzip() is not None or "classes.jar" not in aar.namelist():
            raise SystemExit(f"Corrupt AAR: {name}")
        for abi in ("armeabi-v7a", "arm64-v8a", "x86", "x86_64"):
            if not aar.read(f"jni/{abi}/{lib}").startswith(b"\x7fELF"):
                raise SystemExit(f"Missing ELF: {name}/{abi}")
for name in notices:
    if not (src / name).stat().st_size:
        raise SystemExit(f"Empty license: {name}")
catalog = root / "gradle/libs.versions.toml"
old_catalog = catalog.read_text()
agents = root / "AGENTS.md"
old_agents = agents.read_text()
if old_catalog.count('media3 = "1.9.0"') != 1 or old_agents.count("Media3/ExoPlayer 1.9.0") != 1:
    raise SystemExit("One-time migration no longer applies")
# До этой точки ничего не изменено.
for name in (*names, *notices, "sources.txt", "SHA256SUMS"):
    shutil.copyfile(src / name, dest / name)
catalog.write_text(old_catalog.replace('media3 = "1.9.0"', 'media3 = "1.11.1"'))
agents.write_text(old_agents.replace("Media3/ExoPlayer 1.9.0", "Media3/ExoPlayer 1.11.1"))
print("Prepared matching Media3 and own native AARs; run ordinary build and tests before pushing.")
