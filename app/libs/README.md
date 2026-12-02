# Luna native libraries

Luna uses device MediaCodec for video, dav1d for software AV1, FFmpeg for software audio, and libdovi for Dolby Vision profile conversion. There is no FFmpeg video renderer. The native FFmpeg build contains audio decoders only.

## Rebuilding FFmpeg and AV1

The source revisions, toolchain and NEON checks are pinned in `scripts/build-decoders.sh`. For Media3 1.11.1 install Android SDK 36, NDK 28.2.13676358, CMake 3.22.1, JDK 17, Git, Bash, Meson, Ninja, NASM and Python 3 on Linux.

```bash
bash scripts/build-decoders.sh /tmp/luna-decoders 1.11.1
./gradlew -PlunaMedia3Version=1.11.1 -PlunaDecoderDir=/tmp/luna-decoders assembleDebug testDebugUnitTest
```

The `Native decoders` workflow builds all four Android ABIs, verifies NEON and the audio-only FFmpeg symbols, checks the AARs, compiles the app and runs unit tests. On the one-time migration from Media3 1.9.0, a separate job on `master` replaces the two legacy decoder AARs and the Media3 version together after testing the ordinary build with no Gradle overrides. It refuses to overwrite a branch that has advanced. No release or tag is published.

After migration, the usual Android Studio build or `./gradlew assembleDebug` uses the committed AARs and checks their SHA-256 digests and `sources.txt`. AARs from an older Media3 or from a build containing FFmpeg video codecs are rejected. Keep the two AARs, checksums, source manifest and license notices together when updating native dependencies. AARs from `1.9.0` must not be mixed with `1.11.1`.

Debug APKs exclude LeakCanary 2.14 because of its incompatibility with newer AndroidX Lifecycle. The AV1 throughput experiment remains optional; the ordinary mode retains upstream dav1d settings.

## Audio formats

FFmpeg decoders: Vorbis, Opus, FLAC, ALAC, PCM μ-law/A-law, MP3, AMR-NB/WB, AAC, AC3, E-AC3, DTS, MLP, TrueHD. Android hardware/software codecs and audio passthrough remain available where supported.

## Dolby Vision conversion

`lib-dovi-release.aar` contains the JNI bridge and libdovi from [quietvoid/dovi_tool](https://github.com/quietvoid/dovi_tool), tag `libdovi-3.3.2`, built by the repository's `:dovi` module. This library is independent of Media3 and is not changed by the FFmpeg/dav1d migration. To rebuild with Rust, NDK 27.0.12077973 and CMake 3.22.1 installed:

```bash
./gradlew -Pdovi=true -PdoviAbis=arm64-v8a,armeabi-v7a,x86_64,x86 :dovi:assembleRelease
```

The JNI class `com.lunaplayer.player.DoviBridge` must match the exported native symbols. The bridge uses Luna's namespace directly, with no transitional package. The isolated Dolby Vision AAR build verifies all four ABIs and JNI symbols; it does not assemble an APK. libdovi is MIT; the bridge and conversion code are ported from [Plezy](https://github.com/edde746/plezy) (GPL-3.0). See the root LICENSE and the native source/license files in this directory.

## Русский

Обычная сборка после миграции использует собственные AAR с Media3 1.11.1 без дополнительных параметров Gradle. Для пересборки используйте Linux/WSL и скрипт выше. FFmpeg предназначен только для звука; AV1 обрабатывается системным декодером или dav1d. При замене библиотек сохраняйте `sources.txt`, `SHA256SUMS` и лицензионные файлы. Алгоритм конвертации Dolby Vision не изменён; JNI использует собственный namespace Luna.
