# Intent API: реализация

Пользовательское описание с примерами есть в [README.md](../README.md#intent-api-integration)
и [README_RU.md](../README_RU.md#intent-api-интеграция). Этот документ описывает, как ключи разбираются в коде.
При изменении ключей обновляйте все три документа.

## Точка входа

`PlayerActivity` (`exported`, повторный Intent приходит в `onNewIntent`) принимает `ACTION_VIEW`
для `rtsp`, `http`, `https`, `ftp`, `content`, `file`. Подходят MIME-типы `video/*`, `application/sdp`,
HLS (`application/vnd.apple.mpegurl`, `application/x-mpegURL`), `application/dash+xml`, а также
видео-расширения в пути без MIME-типа (см. `AndroidManifest.xml`). Для не-сетевых URI сначала запрашивается разрешение
`READ_MEDIA_VIDEO` (API 33+) или `READ_EXTERNAL_STORAGE`.

`handleIntent` → `IntentUtils.parseIntent(context, intent)` → `Pair<List<MediaItem>, startIndex>`
→ `PlayerViewModel.loadMedia`. Флаг `return_result` читается отдельно.

## Разбор (`utils/IntentUtils`)

Если есть `video_list`, работает **режим плейлиста**, иначе при наличии `intent.data` разбирается
**одиночный файл**. Если нет ни того ни другого, ничего не открывается (в debug-сборке — тестовое видео).
Запуск из лаунчера (`ACTION_MAIN`) переводит на стартовый экран (`FileBrowserActivity`).

Внутренние ключи стартового экрана (`IntentUtils.EXTRA_HISTORY_KIND/SOURCE/NAME`, `EXTRA_FORCE_M3U`) с префиксом
`top.rootu.dddplayer.` внешним приложениям не нужны: по ним плеер ведет историю «Продолжить просмотр»
и принудительно проверяет ссылку плейлиста на M3U.

### Одиночный файл

| Ключ | Тип | Поле `MediaItem` |
|:---|:---|:---|
| `title` / `android.intent.extra.TITLE` | String | `title` (иначе имя файла из `OpenableColumns.DISPLAY_NAME` или последний сегмент пути) |
| `position` | Int / Long / String | `startPositionMs` (`getLongExtraCompat`) |
| `thumbnail` | String | `posterUri` |
| `headers` | String[] / ArrayList<String> | `headers` (пары имя-значение) |
| `subs`, `subs.name`, `subs.filename` | Uri[] (или ArrayList), String[] | `subtitles`. Если не переданы, для `file://` ищутся файлы рядом с видео (`SubtitleFinder`) |

### Плейлист

| Ключ | Тип | Примечание |
|:---|:---|:---|
| `video_list` | Parcelable[] Uri / ArrayList<Uri> / ArrayList<String> | Обязателен |
| `video_list.name` | String[] | Названия (иначе `filename`, иначе сегмент пути) |
| `video_list.filename` | String[] | Имена файлов |
| `video_list.thumbnail` | String[] | Постеры, пустая строка — без постера |
| `video_list.subtitles` | ArrayList<Bundle> | В каждом Bundle: `uris` (Uri[]) и `names` (String[]) |
| `headers` | String[] | Общие для всех элементов |
| `start_index` | Int | Запасной стартовый индекс (если `intent.data` не совпала ни с одним элементом), приводится к допустимому диапазону |
| `position` | Int / Long / String | Применяется только к элементу, URI которого совпадает с `intent.data` |

Стартовый элемент — тот, чей URI совпадает с `intent.data` (основной способ). `start_index` используется, только если
`intent.data` не задана или не найдена в списке; без обоих стартует первый элемент.

Массивы строк читает `getSmartStringArray`: подходят `String[]`, `ArrayList<String>`, `CharSequence[]`
и `ArrayList<CharSequence>`.

## Позиция от внешнего приложения

`startPositionMs > 0` у стартового элемента:
- при `external_position_mode = APPLY` (по умолчанию) плеер сразу стартует с этой позиции;
- при `= ASK` плеер стартует с 0 и показывает диалог продолжения с этой позицией.

Позиция из Intent приоритетнее сохраненной в плеере. См. [PLAYLISTS.md](PLAYLISTS.md#продолжение-просмотра-handleresumelogic).

## Результат (`return_result = true`)

`PlayerActivity.finish()` вызывает `setResult(RESULT_OK, Intent("top.rootu.dddplayer.intent.result.VIEW"))`:

| Ключ | Тип | Значение |
|:---|:---|:---|
| `data` | Uri | URI текущего (последнего) элемента |
| `position` | Long | Позиция в мс. При завершении видео равна длительности |
| `duration` | Long | Длительность в мс |
| `end_by` | String | `completion` (видео закончилось само; при `return_result` активити закрывается) или `user` |

## Just+ Playlist API (в разработке)

Luna Player принимает `ACTION_VIEW` с вложенным `playlist` Bundle (см. [контракт Just+](https://github.com/just-plus-player/just-plus-player/blob/master/docs/PLAYLIST_API.md)). `items` — Bundle[]/ArrayList<Bundle>, `start_index` — индекс в этом массиве, `position_ms` или `position_sec` — позиции отдельных элементов. `ask_resume` переопределяет режим продолжения; сессионный прогресс не читается и не сохраняется в локальной Room. HTTP-заголовки элемента переопределяют общие без учёта регистра. Поддержаны начальный выбор URI, качества и озвучки, внешние субтитры; метаданные сохраняются в модели. Реализованы итоговый `setResult(RESULT_OK)` с action `com.justplus.player.result`, отправка тех же extras через `result_callback`, отчёты при выходе, уходе в фон, замене сессии и по `report_interval_sec` / `_ms` во время воспроизведения. Массивы `positions_sec` / `positions_ms` содержат -1 для неоткрытых элементов; `history` содержит до 500 посещений с индексом, временем, позицией и длительностью. Состояние хранится в ViewModel, переживает пересоздание экрана, но восстановление после смерти процесса пока не реализовано. Переключение внешних qualities/voices подключено: сохраняется позиция, пауза и идентификатор элемента, отчёт включает актуальный voice_label и URI. Для качества перенос выбора выполняется по разрешению; для озвучки — по названию. Сегменты и расширенные метаданные выбора дорожек в отчётах ещё не подключены. Старый Intent API остаётся доступен.

### Сегменты Just+

Поддержаны `segments` с `duration_ms`, `skip`, `ad` и массив `{type,start,end}`. `start`/`end` — секунды, включая дробные; интервалы пересчитываются к реальной длительности. Некорректные интервалы игнорируются, `post-credits` не предлагается к пропуску. Кнопка выполняет ручную перемотку к концу текущего интервала; в PiP и эфире скрыта. Главы контейнера, онлайн-поиск, автоматический пропуск и `clip_start`/`clip_end` пока не реализованы. При запросе продолжения без явного `ask_resume=false` позиции в последних 5% или в коротком конечном сегменте сбрасываются на начало, если известна опорная длительность.

### Улучшения пропуска по референсу Syntex

Независимые режимы «Выкл. / Кнопка / Автоматически» для заставок и титров (по умолчанию кнопка); разметка на шкале; отмена в течение 8 секунд внутри того же элемента. Автопропуск не повторяется после отмены и при расхождении длительностей более 10% заменяется ручным. Тайминги сохраняют длину сегмента, конечные титры привязываются к концу при более длинном файле, интервалы длиннее трети файла отбрасываются. Это собственная упрощённая реализация принципов [Syntex](https://github.com/SergeiAK/syntex/tree/78d8ec9bb3a879ce550f84d7c8a24c62676ffe8e/app/src/main/java/com/brouken/player/skip), не дословный порт SegmentAdjuster. Главы контейнеров и сетевые источники ещё не подключены.

### Главы локальных файлов

Добавлено ограниченное чтение Matroska Chapters (включая указатель SeekHead) и MP4 Nero `moov/udta/chpl` из seekable `file://` и `content://` источников на IO-потоке. Именованные главы имеют приоритет по типу, близкие границы внешних сегментов (до 3 секунд) привязываются к границам глав. Сюжетные названия не считаются сегментами. Работает и вне Just+. Не поддержаны пока QuickTime chapter track, вложенные главы, сетевые контейнеры, потоковые content-провайдеры без произвольного доступа и онлайн-поиск. Media3 1.9.0 не изменён. Тесты используют синтетические контейнеры; реальные файлы требуют проверки.
