<div align="center">
  <img src="app/src/main/res/drawable-nodpi/luna_logo.webp" width="128" height="128" alt="Luna Player Logo"/>
  <h1>Luna Player</h1>

  <p>
    <a href="LICENSE">
      <img src="https://img.shields.io/badge/License-GPLv3-blue.svg?style=flat-square" alt="License GPL v3"/>
    </a>
    <a href="https://github.com/ivzaislu/LunaPlayer/actions/workflows/android-build.yml">
      <img src="https://github.com/ivzaislu/LunaPlayer/actions/workflows/android-build.yml/badge.svg?branch=master" alt="Android Build"/>
    </a>
    <a href="README_RU.md">
      <img src="https://img.shields.io/badge/Lang-Русский-red.svg?style=flat-square" alt="Читать на русском"/>
    </a>
  </p>

  <p>
    <b>HDR Video Player for Android TV and Mobile</b>
    <br>
    <i>Supports Android 6.0 (API 23) and above.</i>
  </p>
</div>

---

**Luna Player** is an Android TV and mobile video player. Its priorities are 2D/HDR playback and LAMPA compatibility through the Just+ API (in development).

### Key Features

*   **HDR Support**: Direct rendering via SurfaceView for native HDR / Dolby Vision playback on supported displays. Optional Dolby Vision → HEVC compatibility mode and an option to ignore HDR10+ dynamic metadata (play as HDR10).
*   **Audio**: AC3/DTS 5.1 passthrough to receivers via HDMI/Optical, built-in FFmpeg audio decoders, stereo downmix with an adjustable mixer, loudness boost, skip silence.
*   **Advanced Subtitles**: External subtitles via Intent, from files next to a local video (`movie.srt`, `movie.en.srt`) or loaded from a file in the subtitles menu; customizable style (font, size, colors, background, outline, position) with live preview.
*   **Playlists & IPTV**:
    *   Playlists passed by other apps (see Intent API) with posters and subtitles.
    *   M3U / M3U8 playlists with groups (`group-title`, `#EXTGRP`), logos and per-channel HTTP headers (`#EXTVLCOPT`, `#EXTHTTP`). HLS streams are detected and played without a second request.
    *   Start screen: continue watching, saved playlist links (M3U/IPTV) and a built-in file browser for internal storage, SD cards, USB drives, SMB network folders and DLNA media servers; the last watched M3U channel is restored.
    *   Optional **live mode** for playlists with live streams: OK opens the channel list, Left/Right switch channels, Up shows the info panel.
*   **Playback**:
    *   Resume playback (ask / always / never), optional prompt for a position passed by another app.
    *   Configurable network buffer size in MB (limited to the available memory), buffer indicator.
    *   Auto Frame Rate (AFR): switches the display refresh rate (and optionally resolution) to match the video.
    *   Picture-in-Picture on supported mobile devices (optional auto PiP).
    *   Forced aspect ratio (4:3, 16:9, 1.85, 2.35, 2.39), fit / crop / stretch / custom zoom modes.
    *   Playback speed, audio and subtitle track selection with preferred languages.
*   **TV-friendly UI**: remote-control navigation, configurable OK/Up buttons, on-screen clock, exit confirmation, pause dimming for OLED screens; touch gestures on phones (seek, volume, brightness, playlist swipe, pinch to zoom and move the picture).
*   **Languages**: English, Russian, Ukrainian, Belarusian, Chinese (Simplified).

### Releases
Luna Player's own release channel is not configured yet.

### Intent API (Integration)

Initial input support for the nested Just+ `playlist` Bundle is available in the development branch. Basic session reporting via PendingIntent and activity result (`com.luna.player.result`) is implemented; full compatibility is still in development; see [integration status](docs/LUNA_INTEGRATION.md).

You can launch Luna Player from external applications using `Intent.ACTION_VIEW`.

#### Basic Launch (Single Video)
```kotlin
val intent = Intent(Intent.ACTION_VIEW)
intent.setDataAndType(Uri.parse("https://example.com/video.mp4"), "video/*")
intent.setPackage("com.luna.player") // optional: skip the app chooser
intent.putExtra("title", "Big Buck Bunny")
intent.putExtra("thumbnail", "https://example.com/poster.jpg")
intent.putExtra("position", 60_000L) // start at 1:00
startActivity(intent)
```

A single link to an `.m3u`/`.m3u8` file is checked automatically: an M3U channel list opens as a playlist, an HLS stream plays as a video.

#### Supported Extras (Single Video)

| Key | Type | Description |
| :--- | :--- | :--- |
| `title` | String | Video title displayed in the UI (`android.intent.extra.TITLE` is also accepted). If missing, the file name is used. |
| `thumbnail` | String | URL of the poster image. |
| `position` | Long / Int / String | Start position in milliseconds. Depending on the "Position from another app" setting it is applied immediately (default) or offered in the resume dialog. |
| `headers` | String[] | HTTP headers as an array: `["Key1", "Val1", "Key2", "Val2"]`. |
| `return_result`| Boolean | If true, the player returns the playback result to the calling app (see below). |

#### Subtitles (Single Video)
To add external subtitles to a single video, use the following extras:

| Key | Type | Description |
| :--- | :--- | :--- |
| `subs` | Parcelable[] (Uri) | Array of Uris to subtitle files. |
| `subs.name` | String[] | Array of display names (e.g., "English", "Russian"). |
| `subs.filename` | String[] | Array of filenames (optional fallback for name). |

**Example:**
```kotlin
val subUris = arrayOf(Uri.parse(".../sub_en.srt"), Uri.parse(".../sub_ru.srt"))
val subNames = arrayOf("English", "Russian")
intent.putExtra("subs", subUris)
intent.putExtra("subs.name", subNames)
```

#### Playlist Support
To pass a playlist, use the `video_list` extra (ParcelableArray of URIs) along with parallel arrays for metadata.

| Key | Type | Description |
| :--- | :--- | :--- |
| `video_list` | Parcelable[] (Uri) | **Required.** List of video URLs (an `ArrayList<String>` is also accepted). |
| `video_list.name` | String[] | List of titles. |
| `video_list.filename` | String[] | List of filenames (used as titles if names are missing). |
| `video_list.thumbnail` | String[] | List of poster URLs. |
| `video_list.subtitles` | ArrayList&lt;Bundle&gt; | List of subtitles for each video item. |
| `start_index` | Int | Fallback start item index, used only when the intent data does not match any item (otherwise the first item). |
| `headers` | String[] | HTTP headers applied to every item. |
| `position` | Long / Int / String | Start position for the item whose URI equals the intent data. |

**Start item:** playback starts from the item whose URI equals the intent data (`setDataAndType`). `start_index` is only a fallback for when the data is not set or not found in the list; if neither is given, the first item is played.

**Playlist Subtitles Structure:**
The `video_list.subtitles` extra is an `ArrayList` where each `Bundle` corresponds to a video at the same index.
Inside each Bundle:
*   `uris`: Parcelable[] (Uri) - Subtitle files.
*   `names`: String[] - Subtitle names.

**Example (Playlist):**
```kotlin
val videoUris = arrayOf(Uri.parse(".../vid1.mp4"), Uri.parse(".../vid2.mp4"))
val titles = arrayOf("Movie 1", "Movie 2")

// Subtitles for Video 1
val subs1 = Bundle()
subs1.putParcelableArray("uris", arrayOf(Uri.parse(".../vid1_sub.srt")))
subs1.putStringArray("names", arrayOf("English"))

// Subtitles for Video 2 (No subs)
val subs2 = Bundle() 

val subsList = ArrayList<Bundle>()
subsList.add(subs1)
subsList.add(subs2)

// Start from "Movie 2": the intent data selects the start item
intent.setDataAndType(videoUris[1], "video/*")
intent.putExtra("video_list", videoUris)
intent.putExtra("video_list.name", titles)
intent.putParcelableArrayListExtra("video_list.subtitles", subsList)
```

#### Playback Result
When started with `startActivityForResult` and `return_result = true`, the player finishes with `RESULT_OK` and returns:

| Key | Type | Description |
| :--- | :--- | :--- |
| `data` | Uri | URI of the current (last played) item. |
| `position` | Long | Playback position in milliseconds (equals the duration when the video ended). |
| `duration` | Long | Video duration in milliseconds. |
| `end_by` | String | `completion` if the video finished (the player closes automatically), `user` if the user exited. |

### Tech Stack

*   **Language**: Kotlin
*   **Player Core**: Media3 (ExoPlayer) 1.9 with HLS, DASH, SmoothStreaming and RTSP; FFmpeg audio and AV1 decoder extensions
*   **Networking**: OkHttp
*   **Rendering**: direct SurfaceView output for 2D/HDR.
*   **UI**: Android Views, ConstraintLayout, Leanback
*   **Image Loading**: Coil
*   **Database**: Room
*   **Architecture**: MVVM (ViewModel, LiveData, Coroutines)

### Building

*   Requirements: JDK 17, Android SDK (compileSdk 36). Min SDK 23.
*   Unit tests: `./gradlew testDebugUnitTest` (JUnit + Robolectric).
*   Debug build: `./gradlew assembleDebug`. The APK is written to `app/build/outputs/apk/debug/`.
*   The version is taken from git (`versionCode` = commit count, `versionName` = `git describe --tags`), so clone with full history.
*   GitHub Actions runs audits and unit tests on pushes and pull requests to `master`. Verified debug APKs are built on pushes to `master` and manual workflow dispatch.
*   The release workflow is retained; Luna Player's own signed release channel is not configured yet.
*   The FFmpeg and AV1 decoder AARs and the Dolby Vision conversion AAR (`lib-dovi-release.aar`, module `dovi`, built with `./gradlew -Pdovi=true :dovi:assembleRelease`) in `app/libs` are prebuilt; see [app/libs/README.md](app/libs/README.md) to rebuild them.
*   Developer documentation: [AGENTS.md](AGENTS.md) and [docs/](docs/README.md) (in Russian).

### Contributing & Feedback

We welcome contributions from the community! Don't be shy to improve the code, fix bugs, or suggest new features.

*   **Bug Reports**: Found an issue? Please open a [GitHub Issue](https://github.com/ivzaislu/LunaPlayer/issues).
*   **Pull Requests**: Fixes and improvements are welcome. Submit a pull request targeting `master`.
*   **Ideas**: Have a suggestion? Let's discuss it in the Issues section.

### License

This project is licensed under the **GNU General Public License v3.0 (GPLv3)**.

See [LICENSE](LICENSE) and [modification and attribution notices](NOTICES.md). Luna Player is a modified GPLv3 work; original attribution and third-party license notices remain applicable. The software is provided without warranty as specified in the GPL.
Internal settings navigation retains the player's requested TV display mode and logs first-draw timing; the external playback Intent API is unchanged. See [Intent API](docs/INTENT_API.md).

### Project lineage and acknowledgements

**The code Luna Player is built on**

- [**DDD Video Player (DDD Player)**](https://github.com/usmanec/dddplayer) by **usmanec** (GPL-3.0) — the original codebase of Luna Player. Luna Player is an independently developed continuation of DDD Player, with its own identity, interface, architecture and playback integration. Original copyright and applicable license notices are retained; see [NOTICES.md](NOTICES.md).
- [**Plezy**](https://github.com/edde746/plezy) (GPL-3.0) — adapted IEC 61937 audio packers (DTS-HD and TrueHD/MAT) and Dolby Vision Profile 7 conversion code. Source attribution is retained in the relevant files.
- [**Media3**](https://github.com/androidx/media), [**FFmpeg**](https://ffmpeg.org/), [**dav1d**](https://code.videolan.org/videolan/dav1d), [**libdovi**](https://github.com/quietvoid/dovi_tool) and [**SMBJ**](https://github.com/hierynomus/smbj) — playback, decoding, Dolby Vision metadata conversion and SMB access. See the [native library notices](app/libs/README.md) and the in-app legal information for component licenses.

**Interoperability and implementation references**

- [**Just+ Player**](https://github.com/just-plus-player/just-plus-player) and [**LAMPA**](https://github.com/lampa-app/LAMPA) — the external playlist, launch and playback reporting contracts; compatibility remains in development.
- [**Syntex**](https://github.com/SergeiAK/syntex) — reference for public online intro/segment service formats; see [integration notes](docs/LUNA_INTEGRATION.md).

Luna Player is a separate project, not an official release of its upstream projects.
