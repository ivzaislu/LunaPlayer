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
    <a href="README.md">
      <img src="https://img.shields.io/badge/Lang-English-red.svg?style=flat-square" alt="Read in English"/>
    </a>
  </p>

  <p>
    <b>HDR-видеоплеер для Android TV и телефонов</b>
    <br>
    <i>Поддерживает Android 6.0 (API 23) и выше.</i>
  </p>
</div>

---

**Luna Player** — видеоплеер для Android TV и телефонов. Приоритет — воспроизведение 2D/HDR и совместимость с LAMPA через Just+ API (в разработке).

### Основные возможности

*   **Поддержка HDR**: Прямой рендеринг через SurfaceView для нативного воспроизведения HDR / Dolby Vision на поддерживаемых экранах. Режим совместимости Dolby Vision → HEVC и опция игнорировать динамические метаданные HDR10+ (играть как HDR10).
*   **Звук**: Проброс 5.1 (AC3/DTS) на ресиверы через HDMI/Optical, встроенные аудиодекодеры FFmpeg, даунмикс в стерео с настраиваемым микшером, усиление громкости, пропуск тишины.
*   **Субтитры**: Внешние субтитры через Intent, из файлов рядом с локальным видео (`movie.srt`, `movie.ru.srt`) или загрузкой из файла в меню субтитров; настраиваемый стиль (шрифт, размер, цвета, фон, обводка, положение) с предпросмотром.
*   **Плейлисты и IPTV**:
    *   Плейлисты из других приложений (см. Intent API) с постерами и субтитрами.
    *   Плейлисты M3U / M3U8 с группами (`group-title`, `#EXTGRP`), логотипами и HTTP-заголовками для каналов (`#EXTVLCOPT`, `#EXTHTTP`). HLS-потоки распознаются и воспроизводятся без повторного запроса.
    *   Стартовый экран: продолжить просмотр, сохраненные ссылки на плейлисты (M3U/IPTV) и встроенный файловый браузер (внутренняя память, SD-карты, USB-диски, сетевые папки SMB, медиасерверы DLNA); восстановление последнего канала M3U.
    *   Опциональный **эфирный режим** для плейлистов с live-потоками: OK — список каналов, Влево/Вправо — переключение каналов, Вверх — инфопанель.
*   **Воспроизведение**:
    *   Продолжение просмотра (спрашивать / всегда / никогда), опциональный запрос для позиции, переданной другим приложением.
    *   Настраиваемый размер сетевого буфера в МБ (ограничен доступной памятью), индикатор буфера.
    *   Auto Frame Rate (AFR): переключение частоты обновления экрана (и при желании разрешения) под видео.
    *   Картинка в картинке (PiP) на поддерживаемых мобильных устройствах, опционально автоматически.
    *   Принудительное соотношение сторон (4:3, 16:9, 1.85, 2.35, 2.39), режимы вписать / обрезать / растянуть / ручной зум.
    *   Скорость воспроизведения, выбор аудиодорожек и субтитров с предпочитаемыми языками.
*   **Интерфейс для ТВ**: управление с пульта, настраиваемые кнопки OK/Вверх, часы на экране, подтверждение выхода, затемнение на паузе для OLED; жесты на телефонах (перемотка, громкость, яркость, свайп по плейлисту, масштаб и сдвиг картинки двумя пальцами).
*   **Языки**: русский, английский, украинский, белорусский, китайский (упрощенный).

### Релизы
Собственный канал релизов Luna Player пока не настроен.

### Intent API (Интеграция)

В рабочей ветке реализован начальный разбор вложенного `playlist` Bundle Just+. Базовые сессионные отчёты через PendingIntent и результат Activity (`com.luna.player.result`) реализованы; полная совместимость ещё в разработке: [статус интеграции](docs/LUNA_INTEGRATION.md).

Вы можете запускать Luna Player из сторонних приложений, используя `Intent.ACTION_VIEW`.

#### Базовый запуск (Одно видео)
```kotlin
val intent = Intent(Intent.ACTION_VIEW)
intent.setDataAndType(Uri.parse("https://example.com/video.mp4"), "video/*")
intent.setPackage("com.luna.player") // необязательно: без выбора приложения
intent.putExtra("title", "Название фильма")
intent.putExtra("thumbnail", "https://example.com/poster.jpg")
intent.putExtra("position", 60_000L) // старт с 1:00
startActivity(intent)
```

Одиночная ссылка на `.m3u`/`.m3u8` проверяется автоматически: список каналов M3U открывается как плейлист, HLS-поток — как видео.

#### Поддерживаемые параметры (Extras)

| Ключ | Тип | Описание |
| :--- | :--- | :--- |
| `title` | String | Заголовок видео в интерфейсе (также принимается `android.intent.extra.TITLE`). Если его нет, используется имя файла. |
| `thumbnail` | String | Ссылка на изображение постера. |
| `position` | Long / Int / String | Позиция старта в миллисекундах. В зависимости от настройки «Позиция из другого приложения» применяется сразу (по умолчанию) или предлагается в диалоге продолжения. |
| `headers` | String[] | HTTP заголовки массивом: `["Key1", "Val1", "Key2", "Val2"]`. |
| `return_result`| Boolean | Если true, плеер вернет результат просмотра в вызывающее приложение (см. ниже). |

#### Субтитры (Одно видео)
Для добавления внешних субтитров к одиночному видео используйте следующие параметры:

| Ключ | Тип | Описание |
| :--- | :--- | :--- |
| `subs` | Parcelable[] (Uri) | Массив Uri ссылок на файлы субтитров. |
| `subs.name` | String[] | Массив названий (например, "Русский", "English"). |
| `subs.filename` | String[] | Массив имен файлов (опционально). |

**Пример:**
```kotlin
val subUris = arrayOf(Uri.parse(".../sub_ru.srt"), Uri.parse(".../sub_en.srt"))
val subNames = arrayOf("Русский", "English")
intent.putExtra("subs", subUris)
intent.putExtra("subs.name", subNames)
```

#### Поддержка плейлистов
Для передачи плейлиста используйте extra `video_list` (ParcelableArray of URIs) вместе с параллельными массивами метаданных.

| Ключ | Тип | Описание |
| :--- | :--- | :--- |
| `video_list` | Parcelable[] (Uri) | **Обязательно.** Список ссылок на видео (также принимается `ArrayList<String>`). |
| `video_list.name` | String[] | Список названий. |
| `video_list.filename` | String[] | Список имен файлов (используются как названия, если их нет). |
| `video_list.thumbnail` | String[] | Список ссылок на постеры. |
| `video_list.subtitles` | ArrayList&lt;Bundle&gt; | Список субтитров для каждого элемента плейлиста. |
| `start_index` | Int | Запасной индекс стартового элемента: используется, только если data интента не совпала ни с одним элементом (иначе первый элемент). |
| `headers` | String[] | HTTP заголовки для всех элементов. |
| `position` | Long / Int / String | Позиция старта для элемента, URI которого совпадает с data интента. |

**Стартовый элемент:** воспроизведение начинается с элемента, URI которого совпадает с data интента (`setDataAndType`). `start_index` — только запасной вариант, если data не задана или не найдена в списке; если нет ни того, ни другого, играет первый элемент.

**Структура субтитров в плейлисте:**
Параметр `video_list.subtitles` — это `ArrayList`, содержащий объекты `Bundle`. Каждый `Bundle` соответствует видео с тем же индексом в плейлисте.
Внутри каждого Bundle используются ключи:
*   `uris`: Parcelable[] (Uri) - Файлы субтитров.
*   `names`: String[] - Названия языков.

**Пример (Плейлист):**
```kotlin
val videoUris = arrayOf(Uri.parse(".../vid1.mp4"), Uri.parse(".../vid2.mp4"))
val titles = arrayOf("Фильм 1", "Фильм 2")

// Субтитры для Видео 1
val subs1 = Bundle()
subs1.putParcelableArray("uris", arrayOf(Uri.parse(".../vid1_sub.srt")))
subs1.putStringArray("names", arrayOf("Русский"))

// Субтитры для Видео 2 (без субтитров)
val subs2 = Bundle() 

val subsList = ArrayList<Bundle>()
subsList.add(subs1)
subsList.add(subs2)

// Начать с "Фильм 2": стартовый элемент задается data интента
intent.setDataAndType(videoUris[1], "video/*")
intent.putExtra("video_list", videoUris)
intent.putExtra("video_list.name", titles)
intent.putParcelableArrayListExtra("video_list.subtitles", subsList)
```

#### Результат просмотра
Если плеер запущен через `startActivityForResult` с `return_result = true`, при закрытии он вернет `RESULT_OK` и:

| Ключ | Тип | Описание |
| :--- | :--- | :--- |
| `data` | Uri | URI текущего (последнего воспроизведенного) элемента. |
| `position` | Long | Позиция в миллисекундах (при досмотре равна длительности). |
| `duration` | Long | Длительность видео в миллисекундах. |
| `end_by` | String | `completion` — видео досмотрено (плеер закрывается сам), `user` — пользователь вышел. |

### Технологии

*   **Язык**: Kotlin
*   **Ядро плеера**: Media3 (ExoPlayer) 1.9 с HLS, DASH, SmoothStreaming и RTSP; расширения FFmpeg (аудио) и AV1
*   **Сеть**: OkHttp
*   **Рендеринг**: прямой вывод через SurfaceView для 2D/HDR.
*   **UI**: Android Views, ConstraintLayout, Leanback
*   **Загрузка изображений**: Coil
*   **База данных**: Room
*   **Архитектура**: MVVM (ViewModel, LiveData, Coroutines)

### Сборка

*   Требуется JDK 17 и Android SDK (compileSdk 36). Минимальная версия Android — 6.0 (API 23).
*   Юнит-тесты: `./gradlew testDebugUnitTest` (JUnit + Robolectric).
*   Debug-сборка: `./gradlew assembleDebug`, APK появится в `app/build/outputs/apk/debug/`.
*   Версия берется из git (`versionCode` — число коммитов, `versionName` — `git describe --tags`), поэтому клонируйте репозиторий с полной историей.
*   GitHub Actions запускает аудиты и юнит-тесты при push и PR в `master`. Проверенный debug APK собирается при push в `master` и ручном запуске workflow.
*   Релизный workflow сохраняется; собственные подписанные релизы Luna Player ещё не настроены.
*   AAR декодеров FFmpeg и AV1 и AAR конвертации Dolby Vision (`lib-dovi-release.aar`, модуль `dovi`, сборка `./gradlew -Pdovi=true :dovi:assembleRelease`) в `app/libs` уже собраны; как пересобрать — в [app/libs/README.md](app/libs/README.md).
*   Документация для разработчиков: [AGENTS.md](AGENTS.md) и [docs/](docs/README.md).

### Вклад в проект и Обратная связь

Мы приветствуем участие сообщества в развитии проекта! Не стесняйтесь вносить изменения, исправлять ошибки или предлагать новые функции.

*   **Сообщения об ошибках**: Нашли баг? Пожалуйста, создайте [Issue](https://github.com/ivzaislu/LunaPlayer/issues) на GitHub.
*   **Pull Requests**: Исправления и улучшения приветствуются. Направляйте Pull Request в `master`.
*   **Идеи**: Есть предложения? Давайте обсудим их в разделе Issues.

### Лицензия

Этот проект распространяется под лицензией **GNU General Public License v3.0 (GPLv3)**.

См. [LICENSE](LICENSE) и [сведения об изменениях и авторстве](NOTICES.md). Luna Player — модифицированная программа на условиях GPLv3. Уведомления об авторстве и лицензии сторонних компонентов сохраняются. Программа предоставляется без гарантий на условиях GPL.
При переходе в глобальные настройки сохраняется запрошенный плеером режим дисплея ТВ и записывается время до первого кадра; внешний Intent API не изменён. См. [Intent API](docs/INTENT_API.md).

### Происхождение проекта и благодарности

**Кодовая основа Luna Player**

- [**DDD Video Player (DDD Player)**](https://github.com/usmanec/dddplayer) автора **usmanec** (GPL-3.0) — исходная кодовая база Luna Player. Luna Player — самостоятельно развиваемое продолжение DDD Player со своей идентичностью, интерфейсом, архитектурой и интеграцией воспроизведения. Исходные уведомления об авторстве и применимые лицензии сохранены; см. [NOTICES.md](NOTICES.md).
- [**Plezy**](https://github.com/edde746/plezy) (GPL-3.0) — адаптированный код упаковки аудио IEC 61937 (DTS-HD и TrueHD/MAT) и конвертации Dolby Vision Profile 7. Ссылки на источник сохранены в соответствующих файлах.
- [**Media3**](https://github.com/androidx/media), [**FFmpeg**](https://ffmpeg.org/), [**dav1d**](https://code.videolan.org/videolan/dav1d), [**libdovi**](https://github.com/quietvoid/dovi_tool) и [**SMBJ**](https://github.com/hierynomus/smbj) — воспроизведение, декодирование, конвертация метаданных Dolby Vision и доступ по SMB. Лицензии компонентов приведены в [уведомлениях о нативных библиотеках](app/libs/README.md) и юридическом разделе приложения.

**Совместимость и источники сведений о реализации**

- [**Just+ Player**](https://github.com/just-plus-player/just-plus-player) и [**LAMPA**](https://github.com/lampa-app/LAMPA) — контракты внешних плейлистов, запуска и отчётов о воспроизведении; совместимость находится в разработке.
- [**Syntex**](https://github.com/SergeiAK/syntex) — ориентир по публичным форматам онлайн-сервисов поиска вступлений и сегментов; см. [сведения об интеграции](docs/LUNA_INTEGRATION.md).

Luna Player — отдельный проект, а не официальный релиз перечисленных исходных проектов.
