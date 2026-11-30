# Luna Player

Luna Player — форк DDD Video Player для Android / Android TV. Приоритет — интеграция с LAMPA без изменений её исходного кода, сохранение качества 2D/HDR, звука, AFR и стабильности воспроизведения.

## Идентификаторы

- Название: Luna Player.
- applicationId: `com.justplus.player.luna` — LAMPA APK выбирает протокол Just+ по префиксу `com.justplus.player`.
- Namespace: `com.lunaplayer`. Исходники и тесты перенесены в новый пакет. Исключение — внутренний JNI-мост `top.rootu.dddplayer.player.DoviBridge` для совместимости с готовым libdovi AAR; основной код использует фасад в новом namespace. Старые строковые идентификаторы Intent сохранены для обратной совместимости.
- Рабочая ветка: `dev/chatgpt`.
- Канал обновлений исходного проекта отключён до появления собственных релизов Luna.

## Контракт интеграции

Ориентиры: [Just+ Playlist API](https://github.com/just-plus-player/just-plus-player/blob/master/docs/PLAYLIST_API.md), [адаптер LAMPA APK](https://github.com/ivzaislu/LAMPA_apk/blob/optimize-tv-channel-updates/app/src/main/java/top/rootu/lampa/JustPlusPlayer.kt).

План интеграции и очистки:

1. Поддержать вложенный `playlist` Bundle, `items`, `start_index`, заголовки, метаданные и позиции отдельных элементов. Сохранить старый Intent API.
2. Различать отсутствие позиции и явный ноль. В сессионном режиме источником прогресса является LAMPA, не локальная база.
3. Реализовать `result_callback` (PendingIntent), `positions_sec` / `positions_ms`, `history`, `index`, `duration_sec`, `end_by` и периодические отчёты. При новом Intent сначала завершать старую сессию с её callback.
4. Реализовать качество, озвучки, субтитры, сегменты и метаданные интерфейса.
5. Удалить 3D/VR и GL-рендеринг отдельными проверяемыми изменениями, не затрагивая HDR/Dolby Vision и обычный SurfaceView. Первый этап: исключён GL из экрана воспроизведения, отключено определение стереоформата и удалены двойные слои субтитров/буферизации. Удалены глобальная категория 3D, экраны калибровки и обработчик Cardboard URI. Удалены классы OpenGL, алгоритмы стереоскопии, модель 3D и устаревшие настройки. Room 2→3 переносит URI, таймкоды, длительность и дорожки без потери записей. Стереодаунмикс аудио не затронут.
6. Проверить сборку, тесты и работу с оригинальным LAMPA APK без PR в него.

Важно: одного applicationId недостаточно для совместимости; до реализации вложенного API запуск из LAMPA по протоколу Just+ не считается поддержанным.
