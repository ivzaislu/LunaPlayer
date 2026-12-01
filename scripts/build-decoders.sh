#!/usr/bin/env bash
# Build the Media3-compatible FFmpeg and dav1d AARs from pinned sources.
# FFmpeg is audio-only; video uses MediaCodec or dav1d for AV1.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
out="${1:-$root/build/native-decoders}"
mkdir -p "$out"
out="$(cd "$out" && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
: "${sdk:?Set ANDROID_HOME or ANDROID_SDK_ROOT}"
# Только проверенные ревизии; обе нативные библиотеки собираются из одной версии.
version="${2:-1.11.1}"
case "$version" in
    1.9.0)
        media_sha=7cc1056f840ce226598d3b990d4a6f7cd17e2831
        ndk_version=27.0.12077973 ;;
    1.11.1)
        media_sha=8c6678b657ede1e7883fc164ef73ed483c7796c3
        ndk_version=28.2.13676358 ;;
    *) echo "Unsupported Media3 version: $version" >&2; exit 1 ;;
esac
ndk="${ANDROID_NDK_HOME:-$sdk/ndk/$ndk_version}"
[[ -d "$ndk/toolchains/llvm/prebuilt/linux-x86_64" ]] || { echo "Android NDK $ndk_version not found: $ndk" >&2; exit 1; }
actual_ndk="$(sed -n 's/^Pkg.Revision[[:space:]]*=[[:space:]]*//p' "$ndk/source.properties" | tr -d '\r')"
[[ "$actual_ndk" == "$ndk_version" ]] || { echo "Expected NDK $ndk_version, got $actual_ndk" >&2; exit 1; }
echo "Building Media3 $version with NDK $actual_ndk"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

clone_at() {
    local url="$1" sha="$2" dest="$3"
    git init -q "$dest"
    git -C "$dest" remote add origin "$url"
    git -C "$dest" fetch --quiet --depth 1 origin "$sha"
    git -C "$dest" checkout --quiet --detach FETCH_HEAD
    [[ "$(git -C "$dest" rev-parse HEAD)" == "$sha" ]]
}

ffmpeg_sha=c41ff724ede7da657762d61097e26fac296c53bf
dav1d_sha=42b2b24fb8819f1ed3643aa9cf2a62f03868e3aa
cpu_sha=d3b2440fcfc25fe8e6d0d4a85f06d68e98312f5b # cpu_features v0.10.1: modern Clang NEON detection
media="$tmp/media"
clone_at https://github.com/androidx/media.git "$media_sha" "$media"
ff="$media/libraries/decoder_ffmpeg/src/main"
av1="$media/libraries/decoder_av1/src/main"
clone_at https://github.com/FFmpeg/FFmpeg.git "$ffmpeg_sha" "$ff/jni/ffmpeg"
clone_at https://github.com/videolan/dav1d.git "$dav1d_sha" "$av1/jni/dav1d"
clone_at https://github.com/google/cpu_features.git "$cpu_sha" "$av1/jni/cpu_features"

# Проверяем реальный результат определения NEON тем же NDK, которым
# собирается JNI. Старый cpu_features искал __ARM_NEON__ вместо __ARM_NEON,
# из-за чего ARM64 декодер мог завершиться kJniStatusNeonNotSupported.
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
check_neon() {
    local compiler="$1" expected="$2"
    shift 2
    "$toolchain/$compiler" "$@" -std=c++17 \
        -I"$av1/jni/cpu_features/include" -DEXPECT_NEON="$expected" \
        -x c++ -fsyntax-only - <<'CPP'
#include "cpu_features_macros.h"
#if !defined(CPU_FEATURES_ARCH_ANY_ARM)
#error Expected ARM target
#endif
#if !defined(CPU_FEATURES_COMPILED_ANY_ARM_NEON) || CPU_FEATURES_COMPILED_ANY_ARM_NEON != EXPECT_NEON
#error Unexpected NEON capability detection
#endif
CPP
}
check_neon aarch64-linux-android21-clang++ 1
check_neon armv7a-linux-androideabi21-clang++ 1 -mfpu=neon
check_neon armv7a-linux-androideabi21-clang++ 0 -mfpu=vfpv3-d16

# Дополнительно проверяем макросы именно в translation unit JNI, чтобы
# настройки CMake не могли незаметно испортить ARM64 сборку.
python3 - "$av1/jni/dav1d_jni.cc" <<'PY'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
s = p.read_text()
needle = '#include "cpu_features_macros.h"  // NOLINT'
assert s.count(needle) == 1, "Unexpected dav1d JNI source"
p.write_text(s.replace(needle, needle + """
#if defined(CPU_FEATURES_ARCH_AARCH64) && !CPU_FEATURES_COMPILED_ANY_ARM_NEON
#error ARM64 JNI must have NEON enabled
#endif
"""))
PY
echo "NEON compile-time checks passed (ARM64, ARMv7 NEON and non-NEON)"

# FFmpeg только для аудио. Сохраняем исходный набор аудиодекодеров.
codecs=(vorbis opus flac alac pcm_mulaw pcm_alaw mp3 amrnb amrwb aac ac3 eac3 dca mlp truehd)
bash "$ff/jni/build_ffmpeg.sh" "$ff" "$ndk" linux-x86_64 21 "${codecs[@]}"
# Проверяем содержимое каждой статической библиотеки, а не только параметры configure.
for abi in armeabi-v7a arm64-v8a x86 x86_64; do
    archive="$ff/jni/ffmpeg/android-libs/$abi/libavcodec.a"
    symbols="$tmp/ffmpeg-$abi-symbols.txt"
    "$toolchain/llvm-nm" --defined-only --extern-only "$archive" | awk 'NF {print $NF}' > "$symbols"
    for codec in aac ac3 eac3 dca mlp truehd flac opus; do
        grep -Fxq "ff_${codec}_decoder" "$symbols" || { echo "Missing FFmpeg audio decoder $codec ($abi)" >&2; exit 1; }
    done
    if grep -Ex 'ff_(h264|hevc|av1|libdav1d|vp8|vp9|mpeg2video|mpeg4|h263|vc1|wmv3|mjpeg|prores|flv)_decoder' "$symbols"; then
        echo "Unexpected FFmpeg video decoder ($abi)" >&2
        exit 1
    fi
    echo "FFmpeg audio-only symbols verified: $abi"
done
bash "$av1/jni/build_dav1d.sh" "$av1" "$ndk" linux-x86_64

# JNI и статические библиотеки должны использовать тот же NDK.
for module in decoder_ffmpeg decoder_av1; do
    if [[ -f "$media/libraries/$module/build.gradle.kts" ]]; then
        printf '\nandroid.ndkVersion = "%s"\n' "$(basename "$ndk")" >> "$media/libraries/$module/build.gradle.kts"
    else
        printf '\nandroid.ndkVersion = "%s"\n' "$(basename "$ndk")" >> "$media/libraries/$module/build.gradle"
    fi
done
# ndk.dir applies globally and conflicts with other modules' ndkVersion (CXX1104).
# Select the side-by-side NDK via each decoder module's android.ndkVersion.
printf 'sdk.dir=%s\n' "$sdk" > "$media/local.properties"
(
    cd "$media"
    bash ./gradlew --no-daemon -PexternalBuildDir="$tmp/gradle-output" \
        :lib-decoder-ffmpeg:assembleRelease :lib-decoder-av1:assembleRelease
)
for decoder in ffmpeg av1; do
    cp "$tmp/gradle-output/lib-decoder-$decoder/outputs/aar/lib-decoder-$decoder-release.aar" \
       "$out/lib-decoder-$decoder-release.aar"
done
python3 - "$out" <<'PY'
import io, pathlib, sys, zipfile
root = pathlib.Path(sys.argv[1])
abis = ("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
for name, lib, cls in (
    ("ffmpeg", "libffmpegJNI.so", "androidx/media3/decoder/ffmpeg/FfmpegAudioRenderer.class"),
    ("av1", "libdav1dJNI.so", "androidx/media3/decoder/av1/Libdav1dVideoRenderer.class"),
):
    with zipfile.ZipFile(root / f"lib-decoder-{name}-release.aar") as aar:
        with zipfile.ZipFile(io.BytesIO(aar.read("classes.jar"))) as classes:
            assert cls in classes.namelist(), cls
        for abi in abis:
            data = aar.read(f"jni/{abi}/{lib}")
            assert data.startswith(b"\x7fELF") and len(data) > 1024, (abi, lib)
PY
# Preserve provenance and legal notices with the AARs.
cp "$media/LICENSE" "$out/LICENSE-media3"
cp "$ff/jni/ffmpeg/COPYING.LGPLv2.1" "$out/LICENSE-ffmpeg"
cp "$av1/jni/dav1d/COPYING" "$out/LICENSE-dav1d"
cp "$av1/jni/cpu_features/LICENSE" "$out/LICENSE-cpu-features"
printf 'media3=%s\nmedia3_version=%s\nffmpeg=%s\ndav1d=%s\ncpu_features=%s\nndk=%s\ncodecs=%s\n' \
    "$media_sha" "$version" "$ffmpeg_sha" "$dav1d_sha" "$cpu_sha" "$(basename "$ndk")" "${codecs[*]}" > "$out/sources.txt"
(cd "$out" && sha256sum ./*.aar > SHA256SUMS)
echo "Built decoder AARs in $out"
