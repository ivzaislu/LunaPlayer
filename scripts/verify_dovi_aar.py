#!/usr/bin/env python3
"""Verify the native ABI of the rebuilt Dolby Vision AAR without assembling an APK."""
import argparse
import io
import struct
import subprocess
import tempfile
import zipfile
from pathlib import Path

ABIS = {"arm64-v8a": (2, 183), "armeabi-v7a": (1, 40),
        "x86": (1, 3), "x86_64": (2, 62)}
PREFIX = "Java_com_lunaplayer_player_DoviBridge_"
EXPECTED = {PREFIX + name for name in (
    "nativeConvertDv7RpuToDv81", "nativeIsConversionPathReady", "nativeGetBridgeVersion")}


def verify(aar, nm):
    with zipfile.ZipFile(aar) as archive, tempfile.TemporaryDirectory() as tmp:
        names = archive.namelist()
        libs = {name for name in names if name.startswith("jni/") and name.endswith(".so")}
        expected_libs = {f"jni/{abi}/libdovi_bridge.so" for abi in ABIS}
        if libs != expected_libs:
            raise ValueError(f"Unexpected JNI libraries: {sorted(libs)}")
        with zipfile.ZipFile(io.BytesIO(archive.read("classes.jar"))) as classes:
            if any("dddplayer" in name.lower() for name in classes.namelist()):
                raise ValueError("Legacy classes packaged in AAR")
        for abi, (elf_class, machine) in ABIS.items():
            data = archive.read(f"jni/{abi}/libdovi_bridge.so")
            if (data[:4] != b"\x7fELF" or data[4] != elf_class or data[5] != 1
                    or struct.unpack_from("<H", data, 18)[0] != machine):
                raise ValueError(f"Wrong ELF architecture for {abi}")
            file = Path(tmp) / (abi + ".so")
            file.write_bytes(data)
            output = subprocess.check_output([nm, "-D", "--defined-only", str(file)], text=True)
            symbols = {line.split()[-1] for line in output.splitlines() if line.split()}
            jni = {symbol for symbol in symbols if symbol.startswith("Java_")}
            if jni != EXPECTED:
                raise ValueError(f"{abi}: missing {EXPECTED - jni}; unexpected {jni - EXPECTED}")
            print(f"{abi}: ELF architecture and Luna JNI exports verified")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("aar", type=Path)
    parser.add_argument("nm")
    args = parser.parse_args()
    verify(args.aar, args.nm)
