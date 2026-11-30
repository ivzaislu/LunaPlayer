# Luna Player

Luna Player — форк DDD Video Player для Android / Android TV. Приоритет — интеграция с LAMPA без изменений её исходного кода, сохранение качества 2D/HDR, звука, AFR и стабильности воспроизведения.

## Идентификаторы

- Название: Luna Player.
- applicationId: `com.justplus.player.luna` — LAMPA APK выбирает протокол Just+ по префиксу `com.justplus.player`.
- Целевой namespace: `com.lunaplayer`. На первом этапе сохранён исходный namespace `top.rootu.dddplayer`, чтобы отдельно провести миграцию исходников, XML и тестов.
- Рабочая ветка: `dev/chatgpt`.
- Канал обновлений исходного проекта отключён до появления собственных релизов Luna.

## Контракт интеграции

Ориентиры: [Just+ Playlist API](https://github.com/just-plus-player/just-plus-player/blob/master/docs/PLAYLIST_API.md), [адаптер LAMPA APK](https://github.com/ivzaislu/LAMPA_apk/blob/optimize-tv-channel-updates/app/src/main/java/top/rootu/lampa/JustPlusPlayer.kt).

План интеграции и очистки:

1. Поддержать вложенный `playlist` Bundle, `items`, `start_index`, заголовки, метаданные и позиции отдельных элементов. Сохранить старый Intent API.
2. Различать отсутствие позиции и явный ноль. В сессионном режиме источником прогресса является LAMPA, не локальная база.
3. Реализовать `result_callback` (PendingIntent), `positions_sec` / `positions_ms`, `history`, `index`, `duration_sec`, `end_by` и периодические отчёты. При новом Intent сначала завершать старую сессию с её callback.
4. Реализовать качество, озвучки, субтитры, сегменты и метаданные интерфейса.
5. Удалить 3D/VR и GL-рендеринг отдельными проверяемыми изменениями, не затрагивая HDR/Dolby Vision и обычный SurfaceView. Первый этап: исключён GL из экрана воспроизведения, отключено определение стереоформата и удалены двойные слои субтитров/буферизации. Удалены глобальная категория 3D, экраны калибровки и обработчик Cardboard URI. Старые типы и настройки пока сохранены для совместимости. Классы StereoRenderer, StereoGLSurfaceView и ShaderSource удалены; enum AnaglyphType перенесён в модель без изменения имён и порядка. Ещё предстоит удалить модель стереоскопии и связанные алгоритмы.
6. Проверить сборку, тесты и работу с оригинальным LAMPA APK без PR в него.

Важно: одного applicationId недостаточно для совместимости; до реализации вложенного API запуск из LAMPA по протоколу Just+ не считается поддержанным.
