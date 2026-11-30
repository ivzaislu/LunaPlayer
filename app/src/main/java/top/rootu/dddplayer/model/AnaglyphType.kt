package top.rootu.dddplayer.model

// Устаревший тип: имена и порядок сохраняются для Room и старых SharedPreferences.
enum class AnaglyphType {
    // Red-Cyan
    RC_DUBOIS, RC_HALF_COLOR, RC_COLOR, RC_MONO, RC_OPTIMIZED, RC_CUSTOM,

    // Yellow-Blue
    YB_DUBOIS, YB_HALF_COLOR, YB_COLOR, YB_MONO, YB_CUSTOM,

    // Green-Magenta
    GM_DUBOIS, GM_HALF_COLOR, GM_COLOR, GM_MONO, GM_CUSTOM,
    RB_MONO,

    // Откалиброванные в визарде (добавлены в конец: порядковые номера сохранены в настройках)
    RC_CALIBRATED, YB_CALIBRATED, GM_CALIBRATED
}
