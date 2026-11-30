# Вывод видео

Luna Player использует прямой вывод Media3/ExoPlayer в `SurfaceView` внутри `AspectRatioFrameLayout` (`player_fragment.xml`). `PlayerFragment.attachSurfaceToPlayer` подключает поверхность при создании/пересоздании плеера. Это сохраняет прямой путь для HDR, Dolby Vision и туннелирования на поддерживаемых устройствах.

`PlayerUiController` применяет масштаб (`ResizeMode`) и принудительное соотношение сторон (`AspectRatioMode`). PiP использует геометрию `aspect_ratio_frame`. Субтитры выводятся одним `SubtitleView`.

Стереоскопический GL-рендерер, GLSL-шейдеры, Cardboard VR и анаглиф удалены. Миграция Room 2→3 сохраняет прогресс и выбор дорожек; устаревшие 3D-ключи очищаются отдельно в `SettingsRepository`. HDR/Dolby Vision и стереодаунмикс аудио не относятся к удалённой подсистеме.
