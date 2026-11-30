#!/usr/bin/env bash
# Build the Media3-compatible FFmpeg and dav1d AARs from pinned sources.
# FFmpeg's additional native video decoders are preparation only; upstream
# Media3 1.9.0 does not contain a functional FFmpeg video renderer.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
out="${1:-$root/build/native-decoders}"
mkdir -p "$out"
out="$(cd "$out" && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
: "${sdk:?Set ANDROID_HOME or ANDROID_SDK_ROOT}"
# Только проверенные ревизии; обе нативные библиотеки собираются из одной версии.
version="${2:-1.9.0}"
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
cpu_sha=ba4bffa86cbb5456bdb34426ad22b9551278e2c0
media="$tmp/media"
clone_at https://github.com/androidx/media.git "$media_sha" "$media"
ff="$media/libraries/decoder_ffmpeg/src/main"
av1="$media/libraries/decoder_av1/src/main"
clone_at https://github.com/FFmpeg/FFmpeg.git "$ffmpeg_sha" "$ff/jni/ffmpeg"
clone_at https://github.com/videolan/dav1d.git "$dav1d_sha" "$av1/jni/dav1d"
clone_at https://github.com/google/cpu_features.git "$cpu_sha" "$av1/jni/cpu_features"

# Preserve the existing audio formats, and compile common video codecs into
# libavcodec. The native video renderer is a separate integration task.
codecs=(vorbis opus flac alac pcm_mulaw pcm_alaw mp3 amrnb amrwb aac ac3 eac3 dca mlp truehd
        h264 hevc av1 vp8 vp9 mpeg2video mpeg4 h263 vc1 wmv3 mjpeg prores flv)
bash "$ff/jni/build_ffmpeg.sh" "$ff" "$ndk" linux-x86_64 21 "${codecs[@]}"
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
