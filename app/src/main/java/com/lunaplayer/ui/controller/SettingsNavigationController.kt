package com.lunaplayer.ui.controller

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.children
import androidx.core.view.isVisible
import com.lunaplayer.R

/** Навигация Luna Dashboard. Не читает и не записывает настройки воспроизведения. */
internal class SettingsNavigationController(
    private val activity: ComponentActivity,
    private val onPageCreated: (Int) -> Unit = {}
) {
    // Категория настроек: секция в разметке, название и иконка в списке слева
    private data class SettingsCategory(val sectionId: Int, val layoutRes: Int, val titleRes: Int, val iconRes: Int, val descriptionRes: Int, val focusIds: Set<Int>)

    private val categories = listOf(
        SettingsCategory(R.id.section_playback, R.layout.luna_settings_page_playback, R.string.pref_general_header, R.drawable.ic_luna_playback, R.string.luna_page_playback_description, setOf(R.id.item_resume_mode, R.id.item_skip_intro_mode, R.id.item_skip_credits_mode, R.id.item_external_position, R.id.item_default_speed, R.id.item_live_mode, R.id.item_auto_pip)),
        SettingsCategory(R.id.section_ui, R.layout.luna_settings_page_ui, R.string.settings_cat_ui, R.drawable.ic_luna_interface, R.string.luna_page_ui_description, setOf(R.id.item_show_clock, R.id.item_buffer_display, R.id.item_track_change_info, R.id.item_control_buttons, R.id.item_show_index, R.id.item_pause_dim, R.id.item_remember_zoom)),
        SettingsCategory(R.id.section_video, R.layout.luna_settings_page_video, R.string.settings_cat_video, R.drawable.ic_luna_video, R.string.luna_page_video_description, setOf(R.id.item_decoder, R.id.item_av1_throughput, R.id.item_dv, R.id.item_hdr10plus, R.id.item_tunneling, R.id.item_afr, R.id.item_afr_resolution, R.id.item_afr_fps_correction, R.id.item_afr_double_refresh, R.id.item_afr_skip_24, R.id.item_afr_pause, R.id.item_afr_skip_shorts)),
        SettingsCategory(R.id.section_audio, R.layout.luna_settings_page_audio, R.string.settings_cat_audio, R.drawable.ic_luna_audio, R.string.luna_page_audio_description, setOf(R.id.item_audio_lang, R.id.item_remember_audio, R.id.item_audio_priority, R.id.item_audio_decoder, R.id.item_downmix, R.id.item_downmix_config, R.id.item_hd_audio_iec, R.id.item_boost, R.id.item_skip_silence)),
        SettingsCategory(R.id.section_subtitles, R.layout.luna_settings_page_subtitles, R.string.settings_cat_subtitles, R.drawable.ic_luna_subtitles, R.string.luna_page_subtitles_description, setOf(R.id.item_sub_lang, R.id.item_subtitle_auto, R.id.item_subtitle_style)),
        SettingsCategory(R.id.section_network, R.layout.luna_settings_page_network, R.string.settings_cat_network, R.drawable.ic_luna_network, R.string.luna_page_network_description, setOf(R.id.item_buffer_size, R.id.item_online_segment_search)),
        SettingsCategory(R.id.section_control, R.layout.luna_settings_page_control, R.string.settings_cat_control, R.drawable.ic_luna_remote, R.string.luna_page_control_description, setOf(R.id.item_up_action, R.id.item_ok_action, R.id.item_confirm_exit, R.id.item_swipe_action, R.id.item_gesture_volume, R.id.item_back_button)),
        SettingsCategory(R.id.section_app, R.layout.luna_settings_page_app, R.string.pref_sec_app, R.drawable.ic_luna_application, R.string.luna_page_app_description, setOf(R.id.item_app_language, R.id.item_update, R.id.item_diagnostics, R.id.item_licenses, R.id.item_reset_settings, R.id.item_exit))
    )
    private val categoryViews = mutableListOf<View>()
    private var selectedCategory = -1
    private val loadedPages = mutableMapOf<Int, ViewGroup>()
    // Последний пункт с фокусом в каждой категории: при возврате в категорию фокус встает на него
    private val lastFocusedInCategory = mutableMapOf<Int, View>()

    private val scrollView: ScrollView = activity.findViewById(R.id.settings_scrollview)
    private val contentContainer: LinearLayout = activity.findViewById(R.id.settings_content)
    private val btnClose: ImageButton = activity.findViewById(R.id.btn_close)
    private var released = false
    private var focusObserver: ViewTreeObserver? = null
    private val focusListener = ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
        if (!released && isInSettingsContent(newFocus)) lastFocusedInCategory[selectedCategory] = newFocus
    }

    fun setup(savedInstanceState: Bundle?, focusItemId: Int = 0) {
        val savedSection = savedInstanceState?.getInt(STATE_SECTION, View.NO_ID) ?: View.NO_ID
        val restoredCategory = categories.indexOfFirst { it.sectionId == savedSection }
        val focusedCategory = categories.indexOfFirst { focusItemId in it.focusIds }
        setupCategories(when {
            restoredCategory >= 0 -> restoredCategory
            savedInstanceState != null -> savedInstanceState.getInt(STATE_CATEGORY)
            focusedCategory >= 0 -> focusedCategory
            else -> 0
        })
    }

    fun startTrackingFocus() {
        if (released || focusObserver != null) return
        focusObserver = activity.window.decorView.viewTreeObserver.also {
            it.addOnGlobalFocusChangeListener(focusListener)
        }
    }

    fun saveState(outState: Bundle) {
        outState.putInt(STATE_CATEGORY, selectedCategory)
        outState.putInt(STATE_SECTION, categories[selectedCategory].sectionId)
    }

    /** true, если возвращаемся к списку категорий; иначе Activity закрывает настройки. */
    fun handleBack(): Boolean {
        if (!isInSettingsContent(activity.currentFocus)) return false
        categoryViews[selectedCategory].requestFocus()
        return true
    }

    private fun setupCategories(initialCategory: Int) {
        val container = activity.findViewById<LinearLayout>(R.id.settings_categories)
        categories.forEachIndexed { index, category ->
            val view = activity.layoutInflater.inflate(R.layout.item_settings_category, container, false)
            view.findViewById<ImageView>(R.id.category_icon).setImageResource(category.iconRes)
            view.findViewById<TextView>(R.id.category_title).setText(category.titleRes)
            // Пульт: фокус на категории сразу показывает ее настройки
            view.setOnFocusChangeListener { _, hasFocus -> if (hasFocus && selectedCategory >= 0) selectCategory(index) }
            view.setOnClickListener { selectCategory(index) }
            // Вправо - к настройкам категории
            view.setOnKeyListener { _, keyCode, event ->
                keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && event.action == KeyEvent.ACTION_DOWN && focusFirstSetting()
            }
            container.addView(view)
            categoryViews.add(view)
        }
        selectCategory(initialCategory.coerceIn(categories.indices))
    }

    private fun selectCategory(index: Int) {
        if (released || index == selectedCategory) return
        selectedCategory = index
        val category = categories[index]
        val page = loadedPages[index] ?: run {
            val startedAt = SystemClock.elapsedRealtime()
            val section = activity.layoutInflater.inflate(category.layoutRes, contentContainer, false) as ViewGroup
            val inflatedAt = SystemClock.elapsedRealtime()
            section.isVisible = false
            loadedPages[index] = section
            contentContainer.addView(section)
            val bindingAt = SystemClock.elapsedRealtime()
            onPageCreated(category.sectionId)
            val doneAt = SystemClock.elapsedRealtime()
            Log.i("LunaSettings", "pageCreated: section=${category.sectionId} ms=${doneAt - startedAt} inflateMs=${inflatedAt - startedAt} attachMs=${bindingAt - inflatedAt} bindMs=${doneAt - bindingAt}")
            section
        }
        loadedPages.values.forEach { if (it !== page) it.isVisible = false }
        page.isVisible = true
        categoryViews.forEachIndexed { i, view -> view.isSelected = i == index }
        activity.findViewById<TextView>(R.id.settings_category_heading).setText(category.titleRes)
        activity.findViewById<TextView>(R.id.settings_category_description).setText(category.descriptionRes)
        activity.findViewById<ImageView>(R.id.settings_category_icon).setImageResource(category.iconRes)
        scrollView.scrollTo(0, 0)
    }

    /** Фокус на настройки выбранной категории: последний выбранный пункт или первый видимый. */
    private fun focusFirstSetting(): Boolean {
        lastFocusedInCategory[selectedCategory]?.takeIf { it.isShown && it.isFocusable }?.let {
            return it.requestFocus()
        }
        val section = loadedPages[selectedCategory] ?: return false
        val first = section.children.firstOrNull { it.isVisible && it.isFocusable } ?: return false
        return first.requestFocus()
    }

    /** Переход к соседней категории (CH+/CH-, PgUp/PgDn), фокус остается в той же колонке. */
    private fun switchCategory(direction: Int) {
        val index = (selectedCategory + direction).coerceIn(categories.indices)
        if (index == selectedCategory) return
        val inContent = isInSettingsContent(activity.currentFocus)
        selectCategory(index)
        if (!inContent || !focusFirstSetting()) categoryViews[index].requestFocus()
    }

    private fun isInSettingsContent(view: View?): Boolean {
        var current: View? = view
        while (current != null) {
            if (current === contentContainer) return true
            current = current.parent as? View
        }
        return false
    }

    // Пункт, с которого перешли на кнопку закрытия (туда возвращаемся Вниз/Влево)
    private var focusBeforeClose: View? = null

    /** Верхний пункт своей колонки: первая категория или первая видимая настройка категории. */
    private fun isTopItem(view: View?): Boolean {
        if (view == null) return false
        if (view === categoryViews.firstOrNull()) return true
        val section = loadedPages[selectedCategory] ?: return false
        // В сетке верхний ряд может содержать две карточки.
        val firstTop = section.children.filter { it.isVisible && it.isFocusable }.minOfOrNull { it.top }
        return view.parent === section && view.isVisible && view.isFocusable && view.top == firstTop
    }

    fun handleKey(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val focused = activity.currentFocus
            when (event.keyCode) {
                // Вверх с верхнего пункта - на кнопку закрытия
                KeyEvent.KEYCODE_DPAD_UP -> if (isTopItem(focused)) {
                    focusBeforeClose = focused
                    btnClose.requestFocus()
                    return true
                }
                // С кнопки закрытия - обратно к пункту, с которого пришли
                KeyEvent.KEYCODE_DPAD_DOWN -> if (focused === btnClose) {
                    (focusBeforeClose?.takeIf { it.isShown } ?: categoryViews[selectedCategory]).requestFocus()
                    return true
                }
                // Влево из настроек - обратно к списку категорий
                KeyEvent.KEYCODE_DPAD_LEFT -> if (focused === btnClose) {
                    (focusBeforeClose?.takeIf { it.isShown } ?: categoryViews[selectedCategory]).requestFocus()
                    return true
                } else if (focused != null && isInSettingsContent(focused)) {
                    val section = loadedPages[selectedCategory] ?: return false
                    // Сначала соседняя карточка в том же ряду, затем навигация по разделам.
                    val left = section.children.firstOrNull {
                        it.isVisible && it.isFocusable && it.top == focused.top && it.right <= focused.left
                    }
                    if (left?.requestFocus() != true) categoryViews[selectedCategory].requestFocus()
                    return true
                }
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> {
                    switchCategory(-1)
                    return true
                }
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> {
                    switchCategory(1)
                    return true
                }
            }
        }
        return false
    }

    fun handleInitialFocus(focusItemId: Int, onFocused: (Int) -> Unit) {
        val categoryIndex = categories.indexOfFirst { focusItemId in it.focusIds }
        if (categoryIndex >= 0) selectCategory(categoryIndex)
        val viewToFocus = if (focusItemId != 0) activity.findViewById<View>(focusItemId) else null
        if (viewToFocus != null) {
            viewToFocus.post {
                if (released) return@post
                // requestFocus сам прокручивает список к пункту
                if (!viewToFocus.requestFocus()) categoryViews[selectedCategory].requestFocus()

                onFocused(focusItemId)
            }
        } else {
            categoryViews[selectedCategory].post {
                if (!released) categoryViews[selectedCategory].requestFocus()
            }
        }
    }

    /** Не оставляем наблюдатель фокуса и отложенные переходы после уничтожения Activity. */
    fun release() {
        if (released) return
        released = true
        focusObserver?.takeIf { it.isAlive }?.removeOnGlobalFocusChangeListener(focusListener)
        // После присоединения View прежний ViewTreeObserver может уже быть заменён.
        activity.window.decorView.viewTreeObserver.takeIf { it.isAlive }?.removeOnGlobalFocusChangeListener(focusListener)
        focusObserver = null
        categoryViews.forEach {
            it.onFocusChangeListener = null
            it.setOnClickListener(null)
            it.setOnKeyListener(null)
        }
        lastFocusedInCategory.clear()
        loadedPages.clear()
        focusBeforeClose = null
    }

    private companion object {
        const val STATE_CATEGORY = "settings_category"
        const val STATE_SECTION = "settings_section"
    }
}
