# AGENTS.md

Памятка для AI-агентов и новых разработчиков. Прочитайте ее целиком перед изменениями.
Подробности по подсистемам лежат в [docs/](docs/README.md).

## Что это за проект

Luna Player (`com.justplus.player.luna`) — видеоплеер для Android TV и телефонов (minSdk 23, targetSdk 34,
compileSdk 36). Происхождение и условия лицензирования указаны в [README](README.md#license). Приоритет — 2D/HDR и совместимость с LAMPA через Just+ Playlist API.
3D/VR удалены. Поддерживаются Intent, M3U/IPTV, PiP, AFR и микшер аудиодаунмикса. Namespace `com.lunaplayer`.

Модуль один — `:app`. Kotlin, Android Views (без Compose UI), MVVM на LiveData и корутинах.
Плеер построен на Media3/ExoPlayer 1.11.1, сеть идет через OkHttp 5. Настройки видео хранятся в Room,
глобальные — в SharedPreferences, постеры грузит Coil 2. Декодеры ffmpeg-audio и AV1 и нативная конвертация Dolby Vision P7 → 8.1 (модуль `dovi`, собирается
только с `-Pdovi=true`) подключены как AAR из `app/libs`.

## Сборка и проверка

```bash
./gradlew testDebugUnitTest      # юнит-тесты (JUnit + Robolectric)
./gradlew assembleDebug          # сборка APK
./gradlew assembleRelease        # релиз (minify выключен)
```

- Нужен JDK 17 и Android SDK (compileSdk 36). Версия приложения берется из git:
  `versionCode = git rev-list --count HEAD`, `versionName = git describe --tags --dirty`.
  Поэтому нужна полная история (`fetch-depth: 0`), а в shallow-клоне версия будет неправильной.
- CI: `.github/workflows/android-build.yml` на push в `master` и PR в `master` запускает аудиты и юнит-тесты; push в `master` также собирает и проверяет debug APK.
  Debug APK собирается только при ручном запуске workflow; отчеты тестов сохраняются при ошибках.
- Релиз: `.github/workflows/release.yml` запускается на тег `vX.Y.Z` (`git tag v1.2.5 && git push origin v1.2.5`).
  Он собирает `assembleRelease`, подписывает APK ключом из приватного репозитория (секреты `KEYSTORE_*`,
   `RELEASE_SIGN_*`) и публикует GitHub Release с `app-release.apk`. Канал встроенного обновления Luna пока отключен.
  Подпись настраивается в `app/build.gradle.kts` из переменных окружения, без них релиз собирается неподписанным.
- **Тесты:** `app/src/test` — JVM юнит-тесты. Чистая логика тестируется на JUnit, код с Android API
  (`Uri`, `SharedPreferences`, `org.json`, `SystemClock`) — под `RobolectricTestRunner`
  (`src/test/resources/robolectric.properties`: SDK 34 и простой `Application` вместо `App`).
  Синглтоны `SettingsRepository`/`AppDatabase` в тестах сбрасываются через reflection (см. `SettingsRepositoryTest`).
  Новую логику (парсеры, расчеты, настройки и их миграции) покрывайте тестами. UI-тестов нет.
- Если Android SDK недоступен (облачная песочница), тесты и компиляцию проверяет только CI. Поэтому:
  - перечитывайте свой diff и проверяйте импорты, порядок инициализации свойств и ссылки на ресурсы;
  - проверяйте, что каждый `R.string.*`, `R.id.*`, `R.layout.*` и `R.drawable.*` существует;
  - не пушьте наугад: одна выверенная правка лучше трех.

## Карта кода

```
app/src/main/java/com/lunaplayer/
├── App.kt                      Application: CrashHandler, локаль
├── data/                       SettingsRepository (SharedPreferences + Room), VideoSettings, AppDatabase
├── model/                      MediaItem, SubtitleItem, ResizeMode,
│                               AspectRatioMode, PlaybackSpeed, MenuItem
├── player/                     PlayerManager (ExoPlayer, OkHttp, источники, M3U-проба),
│                               NetworkBufferLoadControl, PrefetchingDataSource, ParsingDataSource
├── logic/                      Чистая логика: M3uParser, TrackLogic, AudioMixerLogic,
│                               Matroska/Mp4/UnifiedMetadataReader, SettingsMutator, DeviceInfoLogic,
│                               UpdateManager
├── viewmodel/                  PlayerViewModel (центр всего),
│                               GlobalSettingsViewModel, UpdateViewModel
├── ui/                         PlayerActivity (Intent, PiP, результат), PlayerFragment (экран плеера),
│                               GlobalSettingsActivity, FileBrowserActivity (файлы), DeviceInfoActivity (диагностика),
│                               CrashActivity
│   ├── controller/             PlayerUiController (вьюхи), PlayerInputHandler (пульт),
│   │                           PlayerTouchHandler (жесты), PlayerTimerController (таймеры, часы)
│   ├── adapter/                RecyclerView адаптеры меню/плейлиста
│   └── wiget/                  OutlineTextView (часы с обводкой), CenterLayoutManager
└── utils/                      IntentUtils (разбор Intent), MediaFormatHelper, CrashHandler,
                                LocaleUtils, DeviceInfoCollector, afr/*
```

Самые большие файлы: `PlayerViewModel.kt`, `PlayerFragment.kt`, `PlayerUiController.kt`,
`GlobalSettingsActivity.kt` и `PlayerManager.kt`. Читайте их по частям через grep по именам функций.

## Ключевые потоки (кратко)

1. **Запуск:** `PlayerActivity.onCreate` разбирает Intent (`IntentUtils.parseIntent`) и вызывает
   `PlayerViewModel.loadMedia`. Запуск из лаунчера открывает стартовый экран `FileBrowserActivity`:
   «Продолжить просмотр», плейлисты по ссылке (`forceM3uProbe = true`), хранилища, SMB и DLNA.
2. **Загрузка:** `loadMedia` проверяет одиночную ссылку `.m3u`/`.m3u8` через `PlayerManager.expandM3u`.
   Ссылка скачивается один раз, HLS (`#EXT-X-`) отдается плееру из `PrefetchStore`.
   Затем `loadPlaylist` (VM) передает список в `PlayerManager.loadPlaylist`, а тот собирает `MediaSource`.
3. **Вывод:** видео идет напрямую в `SurfaceView` внутри `AspectRatioFrameLayout` (HDR и туннелирование).
4. **Состояние UI:** `PlayerViewModel` отдает LiveData, `PlayerFragment.observeViewModel` их рисует.
   Одноразовые события оборачиваются в `Event<T>` или сбрасываются в null.
5. **Настройки:** глобальные лежат в `SettingsRepository` (SharedPreferences), а для каждого видео —
   в Room `VideoSettings` по URI (позиция, длительность, дорожки).
   При смене «жестких» настроек (`getHardSettingsSignature`) плеер пересоздается, остальные применяются на лету.

Подробно: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/PLAYBACK.md](docs/PLAYBACK.md),
[docs/PLAYLISTS.md](docs/PLAYLISTS.md), [docs/RENDERING.md](docs/RENDERING.md),
[docs/SETTINGS.md](docs/SETTINGS.md), [docs/INTENT_API.md](docs/INTENT_API.md).

## Правила проекта (обязательно)

- **Не ломайте текущее поведение воспроизведения.** Новую функциональность добавляйте за опцией,
  а значения по умолчанию подбирайте так, чтобы у существующих пользователей ничего не поменялось.
  Примеры из истории проекта: PiP по умолчанию выключен, эфирный режим тоже выключен,
  внешняя позиция по умолчанию применяется сразу.
- **TLS trust-all в `PlayerManager` оставлен намеренно.** На старых Android устарели корневые сертификаты,
  и видео с недоверенным сертификатом лучше, чем видео, которое не открывается.
  Не «чините» это и не предлагайте как замечание ревью.
- **Буфер в МБ** (`NetworkBufferLoadControl`) применяется только к сетевому видео.
  Локальные файлы используют прежние параметры (15–50 с), сетевой «Авто» дозагружает 48–50 с.
  Предзагрузка Just+ — до 10 с следующего элемента, только если текущая загрузка остановлена и есть запас памяти.
  Размер всегда ограничен кучей: `maxBufferBytesForHeap()`, резерв `clamp(heap/2, 64 МБ, 160 МБ)`.
- **M3U:** HLS отсекается по любому тегу `#EXT-X-`. Повторного запроса нет: ответ пробы
  переиспользуется одноразово через `PrefetchStore` (TTL 30 с), иначе теряются одноразовые токены.
- **Последний канал** восстанавливается только для M3U-плейлиста и только по точному URI.
- **Строки:** любая новая строка добавляется во все 5 локалей: `values` (en), `values-ru`, `values-uk`,
  `values-be`, `values-zh-rCN`. Хардкодить текст в UI нельзя.
- **Лицензии:** новая библиотека в APK или код, перенесенный из другого проекта, добавляется
  в `OpenSourceLicenses` (диалог правовой информации через карточку Luna Player в разделе «Приложение»), у перенесенного кода — еще и ссылка на источник в шапке файла.
- **Комментарии в коде пишутся на русском**, коротко и по делу, в стиле окружающего кода.
- **Миграции настроек:** если меняется смысл ключа, добавьте миграцию в `SettingsRepository`
  (пример: `show_clock = false` превращается в `clock_transparency = CLOCK_OFF`).
  Не переиспользуйте старый ключ с новым смыслом.
- Новая настройка должна пройти весь путь: геттер и сеттер в `SettingsRepository`, `GlobalSettingsViewModel`,
  вьюха и обработчик в `GlobalSettingsActivity` и `activity_global_settings.xml`, строки во всех локалях.
  Если для нее нужен перезапуск плеера, добавьте ее в `getHardSettingsSignature()`. См. [docs/SETTINGS.md](docs/SETTINGS.md).

## Частые ловушки

- **Порядок инициализации свойств в `PlayerUiController`.** Свойства инициализируются сверху вниз.
  Если свойство обращается к `controlsView` и другим полям, объявленным ниже, сборка упадет с ошибкой
  `Variable '...' must be initialized`. Новые поля объявляйте после тех, от которых они зависят.
- **LiveData:** в главном потоке используйте `.value`, из корутин на IO и из колбэков других потоков — `postValue`.
  Помните, что `postValue` асинхронный, и следом читать `.value` нельзя.
- **`mediaId` у Media3 `MediaItem` равен `MediaItem.uuid`** из модели проекта. По нему сопоставляются
  текущий элемент, плейлист, группы и зап-переключение. `absoluteIndex` — индекс в полном плейлисте
  (без фильтра по группе).
- **Колбэки диалогов** храните в полях, а не захватывайте в лямбде один раз при создании диалога.
  Иначе после переоткрытия будут вызываться устаревшие ссылки (такая ошибка уже была в плейлисте).
- **`isRecoveringFromError`:** при перезагрузке после IO-ошибки `onMediaItemTransition` приходит для того же видео.
  В этот момент нельзя сбрасывать счетчик повторов и настройки видео.
- **Вывод видео.** Единственная поверхность воспроизведения — `SurfaceView`. Не добавляйте промежуточный GL-путь: это может нарушить HDR и туннелирование.
- **Ребрендинг:** `python3 -B scripts/audit_identity.py` проверяет все текстовые файлы и пути. Старый бренд в поставляемом коде запрещён, кроме точечных исключений: JNI ABI предсобранного AAR и юридическая атрибуция. Переходные идентификаторы и миграция старого имени базы на этапе разработки не нужны. Не скрывайте эти идентификаторы обфускацией и не удаляйте сведения об авторстве. Тесты и документация могут содержать исторические упоминания.
- **JNI libdovi:** `top.rootu.dddplayer.player.DoviBridge` — исключение из нового namespace: имя класса входит в символы JNI предсобранного AAR. Не переименовывайте его без согласованной пересборки библиотеки. В коде используйте фасад `com.lunaplayer.player.DoviBridge`.
- **Интент-ключи** читает только `IntentUtils`. Если меняете их, обновите README.md, README_RU.md и docs/INTENT_API.md.

## Git и PR

- Рабочая ветка проекта — `master` в `ivzaislu/LunaPlayer`. PR направляйте в `master`.
  Историческую ветку `main` не изменяйте. Force-push запрещён.
- Сообщения коммитов пишутся по Conventional Commits на английском: `type(scope): summary`, где type —
  `feat`/`fix`/`refactor`/`docs`, а scope — `player`/`ui`/`buffer`/`live`/`intent`/`render`/...
  Если коммит закрывает issue, номер ставится в конце: `feat(ui): forced aspect ratio (#17)`.
  Одна логическая правка — один коммит.
