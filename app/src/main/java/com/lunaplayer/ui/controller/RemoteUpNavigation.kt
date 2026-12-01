package com.lunaplayer.ui.controller

import com.lunaplayer.data.SettingsRepository

/** Два отдельных нажатия вверх: сначала нижняя панель, затем меню. */
internal class RemoteUpNavigation {
    enum class Action { SHOW_CONTROLS, SHOW_MENU, CONSUME, NAVIGATE }

    private var menuArmed = false

    fun onUp(mode: Int, controlsVisible: Boolean, repeated: Boolean): Action {
        if (!controlsVisible) menuArmed = false
        if (repeated) {
            return if (!controlsVisible || menuArmed) Action.CONSUME else Action.NAVIGATE
        }
        if (controlsVisible) {
            val open = menuArmed && mode == SettingsRepository.UP_ACTION_CONTROLS
            menuArmed = false
            return if (open) Action.SHOW_MENU else Action.NAVIGATE
        }
        return when (mode) {
            SettingsRepository.UP_ACTION_CONTROLS -> {
                menuArmed = true
                Action.SHOW_CONTROLS
            }
            SettingsRepository.UP_ACTION_MENU -> Action.SHOW_MENU
            else -> Action.CONSUME
        }
    }

    /** Другие кнопки прерывают последовательность, чтобы сохранить навигацию по панели. */
    fun reset() {
        menuArmed = false
    }
}
