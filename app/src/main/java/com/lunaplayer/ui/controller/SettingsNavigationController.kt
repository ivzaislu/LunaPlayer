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
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import com.lunaplayer.R
import com.lunaplayer.utils.IntentUtils
import com.lunaplayer.utils.startupTrace

/** Навигация Luna Dashboard. Не читает и не записывает настройки воспроизведения. */
internal class SettingsNavigationController(
    private val activity: ComponentActivity,
    private val inflatePage: ((Int, ViewGroup, (ViewGroup) -> Unit) -> Unit)? = null,
    private val root: View = activity.window.decorView,
    private var openedAt: Long = activity.intent?.getLongExtra(IntentUtils.EXTRA_SETTINGS_OPENED_AT, 0L) ?: 0L,
    private val onPageCreated: (Int) -> Unit = {}
) {
    // Категория настроек: секция в разметке, название и иконка в списке слева
    private data class SettingsCategory(val sectionId: Int, val layoutRes: Int, val titleRes: Int, val iconRes: Int, val descriptionRes: Int, val focusIds: Set<Int>)

    private val categoryViews = mutableListOf<View>()
    private var selectedCategory = -1
    private var selectedAt = 0L
    private var firstPagePresented = false
    private val loadedPages = mutableMapOf<Int, ViewGroup>()
    private val preparedPages = mutableMapOf<Int, ViewGroup>()
    private var inflatingIndex: Int? = null
    private var pendingRightIndex: Int? = null
    private var pendingInitialFocus: Pair<Int, (Int) -> Unit>? = null
    // Последний пункт с фокусом в каждой категории: при возврате в категорию фокус встает на него
    private val lastFocusedInCategory = mutableMapOf<Int, View>()

    private val scrollView: ScrollView = root.findViewById(R.id.settings_scrollview)
    private val contentContainer: LinearLayout = root.findViewById(R.id.settings_content)
    private val btnClose: ImageButton = root.findViewById(R.id.btn_close)
    private val categoryHeading: TextView = root.findViewById(R.id.settings_category_heading)
    private val categoryDescription: TextView = root.findViewById(R.id.settings_category_description)
    private val categoryIcon: ImageView = root.findViewById(R.id.settings_category_icon)
    private var released = false
    private var active = true
    private var presentationGeneration = 0L
    private var focusObserver: ViewTreeObserver? = null
    private val focusListener = ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
        if (!released && active && isInSettingsContent(newFocus)) lastFocusedInCategory[selectedCategory] = newFocus
    }

    fun setup(savedInstanceState: Bundle?, focusItemId: Int = 0) {
        setupCategories(initialCategory(savedInstanceState, focusItemId))
    }

    fun startTrackingFocus() {
        if (released || !active || focusObserver != null) return
        focusObserver = root.viewTreeObserver.also {
            it.addOnGlobalFocusChangeListener(focusListener)
        }
    }

    /** Keep attached pages, but stop navigation, focus callbacks and speculative preloads. */
    fun suspendPresentation() {
        if (released || !active) return
        active = false
        presentationGeneration++
        pendingRightIndex = null
        pendingInitialFocus = null
        focusBeforeClose = null
        lastFocusedInCategory.clear()
        stopTrackingFocus()
    }

    /** Reopen on the normal entry category; do not bind or inflate a cached page again. */
    fun resumePresentation(requestedAt: Long, focusItemId: Int, onFocused: (Int) -> Unit) {
        if (released || active) return
        active = true
        presentationGeneration++
        openedAt = requestedAt
        firstPagePresented = false
        val index = initialCategory(null, focusItemId)
        if (selectedCategory == index) {
            selectedAt = requestedAt
            scrollView.scrollTo(0, 0)
            showSelectedPage()
        } else {
            selectCategory(index, requestedAt)
        }
        handleInitialFocus(focusItemId, onFocused)
        startTrackingFocus()
    }

    private fun stopTrackingFocus() {
        focusObserver?.takeIf { it.isAlive }?.removeOnGlobalFocusChangeListener(focusListener)
        root.viewTreeObserver.takeIf { it.isAlive }?.removeOnGlobalFocusChangeListener(focusListener)
        focusObserver = null
    }

    fun saveState(outState: Bundle) {
        outState.putInt(STATE_CATEGORY, selectedCategory)
        outState.putInt(STATE_SECTION, categories[selectedCategory].sectionId)
    }

    /** true, если возвращаемся к списку категорий; иначе Activity закрывает настройки. */
    fun handleBack(): Boolean {
        if (!active || released || !isInSettingsContent(root.findFocus())) return false
        categoryViews[selectedCategory].requestFocus()
        return true
    }

    private fun setupCategories(initialCategory: Int) {
        val container = root.findViewById<LinearLayout>(R.id.settings_categories)
        val initialIndex = initialCategory.coerceIn(categories.indices)
        val requestedAt = SystemClock.elapsedRealtime()
        // The first page can inflate concurrently with the rail. Never do this in the synchronous test path.
        if (inflatePage != null) requestPage(initialIndex)
        startupTrace("settings.rail") {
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
        }
        selectCategory(initialIndex, requestedAt)
    }

    private fun selectCategory(index: Int, requestedAt: Long = SystemClock.elapsedRealtime()) {
        if (released || !active || index == selectedCategory) return
        selectedCategory = index
        selectedAt = requestedAt
        pendingRightIndex = null
        pendingInitialFocus = null
        val category = categories[index]
        loadedPages.values.forEach { if (it.isVisible) it.isVisible = false }
        categoryViews.forEachIndexed { i, view ->
            if (view.isSelected != (i == index)) view.isSelected = i == index
        }
        categoryHeading.setText(category.titleRes)
        categoryDescription.setText(category.descriptionRes)
        categoryIcon.setImageResource(category.iconRes)
        scrollView.scrollTo(0, 0)
        showSelectedPage()
    }

    /** At most one inflation is in flight. A newer selection always wins over a preload. */
    private fun showSelectedPage() {
        if (released || !active || selectedCategory !in categories.indices) return
        val index = selectedCategory
        val existing = loadedPages[index]
        if (existing != null) {
            existing.isVisible = true
            logPageReady(index, existing, cached = true)
            restorePendingFocus(index)
            return
        }
        val prepared = preparedPages.remove(index)
        if (prepared != null) {
            val startedAt = SystemClock.elapsedRealtime()
            prepared.isVisible = false
            loadedPages[index] = prepared
            contentContainer.addView(prepared)
            val attachedAt = SystemClock.elapsedRealtime()
            onPageCreated(categories[index].sectionId)
            prepared.isVisible = true
            logPageReady(index, prepared, cached = false)
            Log.i("LunaSettings", "pageBound: section=${categories[index].sectionId} attachMs=${attachedAt - startedAt} bindMs=${SystemClock.elapsedRealtime() - attachedAt}")
            restorePendingFocus(index)
        } else {
            requestPage(index)
        }
    }

    private fun requestPage(index: Int) {
        if (released || !active || inflatingIndex != null || index in loadedPages || index in preparedPages) return
        inflatingIndex = index
        val category = categories[index]
        val startedAt = SystemClock.elapsedRealtime()
        val finished: (ViewGroup) -> Unit = { page ->
            inflatingIndex = null
            if (!released) {
                preparedPages[index] = page
                Log.i("LunaSettings", "pageInflated: section=${category.sectionId} elapsedMs=${SystemClock.elapsedRealtime() - startedAt} asyncRequested=${inflatePage != null}")
                // Never attach or bind an unselected page. A late result cannot replace the active page.
                if (active && (selectedCategory == index || selectedCategory !in loadedPages)) showSelectedPage()
            }
        }
        val async = inflatePage
        if (async != null) async(category.layoutRes, contentContainer, finished)
        else finished(activity.layoutInflater.inflate(category.layoutRes, contentContainer, false) as ViewGroup)
    }

    /** Keep one likely next page ready without binding it or measuring hidden views. */
    private fun preloadNeighbor(index: Int) {
        if (inflatePage == null || inflatingIndex != null || released || !active) return
        // Discard detached pages that are no longer adjacent to limit memory use on TV boxes.
        preparedPages.keys.retainAll(setOf(index - 1, index + 1))
        val neighbor = listOf(index + 1, index - 1).firstOrNull {
            it in categories.indices && it !in loadedPages && it !in preparedPages
        } ?: return
        requestPage(neighbor)
    }

    /** Shell firstPreDraw is not the same as a fully usable settings page. */
    private fun logPageReady(index: Int, page: View, cached: Boolean) {
        val requestedAt = selectedAt
        val generation = presentationGeneration
        page.doOnPreDraw {
            if (!released && active && presentationGeneration == generation && selectedCategory == index && selectedAt == requestedAt && page.isShown) {
                val now = SystemClock.elapsedRealtime()
                Log.i("LunaSettings", "pageReady: section=${categories[index].sectionId} selectionMs=${now - requestedAt} cached=$cached")
                if (!firstPagePresented) {
                    firstPagePresented = true
                    val launchMs = if (openedAt in 1L..now) now - openedAt else -1L
                    Log.i("LunaSettings", "firstPageReady: launchMs=$launchMs")
                }
                // Neighbor work must not compete with the first selected page's measure/draw.
                page.post {
                    if (!released && active && presentationGeneration == generation && selectedCategory == index && selectedAt == requestedAt) preloadNeighbor(index)
                }
            }
        }
    }

    private fun restorePendingFocus(index: Int) {
        val initial = pendingInitialFocus
        if (initial != null) {
            pendingInitialFocus = null
            focusInitialItem(initial.first, initial.second)
        } else if (pendingRightIndex == index) {
            pendingRightIndex = null
            if (root.findFocus() === categoryViews[index]) focusFirstSetting()
        }
    }

    /** Фокус на настройки выбранной категории: последний выбранный пункт или первый видимый. */
    private fun focusFirstSetting(): Boolean {
        lastFocusedInCategory[selectedCategory]?.takeIf { it.isShown && it.isFocusable }?.let {
            return it.requestFocus()
        }
        val section = loadedPages[selectedCategory] ?: run {
            if (inflatePage != null && !released && selectedCategory in categories.indices) {
                pendingRightIndex = selectedCategory
                return true
            }
            return false
        }
        val first = section.children.firstOrNull { it.isVisible && it.isFocusable } ?: return false
        return first.requestFocus()
    }

    /** Переход к соседней категории (CH+/CH-, PgUp/PgDn), фокус остается в той же колонке. */
    private fun switchCategory(direction: Int) {
        val index = (selectedCategory + direction).coerceIn(categories.indices)
        if (index == selectedCategory) return
        val inContent = isInSettingsContent(root.findFocus())
        selectCategory(index)
        if (index !in loadedPages) {
            categoryViews[index].requestFocus()
            if (inContent) pendingRightIndex = index
        } else if (!inContent || !focusFirstSetting()) {
            categoryViews[index].requestFocus()
        }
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
        if (released || !active) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            val focused = root.findFocus()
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
        if (released || !active) return
        val categoryIndex = categories.indexOfFirst { focusItemId in it.focusIds }
        if (categoryIndex >= 0) selectCategory(categoryIndex)
        if (categoryIndex >= 0 && categoryIndex !in loadedPages) {
            pendingInitialFocus = focusItemId to onFocused
            categoryViews[selectedCategory].requestFocus()
        } else {
            focusInitialItem(focusItemId, onFocused)
        }
    }

    private fun focusInitialItem(focusItemId: Int, onFocused: (Int) -> Unit) {
        val index = selectedCategory
        val generation = presentationGeneration
        val viewToFocus = if (focusItemId != 0) root.findViewById<View>(focusItemId) else null
        if (viewToFocus != null) {
            viewToFocus.post {
                if (released || !active || presentationGeneration != generation || selectedCategory != index) return@post
                if (!viewToFocus.requestFocus()) categoryViews[index].requestFocus()
                onFocused(focusItemId)
            }
        } else {
            categoryViews[index].post {
                if (!released && active && presentationGeneration == generation && selectedCategory == index) categoryViews[index].requestFocus()
            }
        }
    }

    /** Не оставляем наблюдатель фокуса и отложенные переходы после уничтожения Activity. */
    fun release() {
        if (released) return
        released = true
        stopTrackingFocus()
        categoryViews.forEach {
            it.onFocusChangeListener = null
            it.setOnClickListener(null)
            it.setOnKeyListener(null)
        }
        lastFocusedInCategory.clear()
        loadedPages.clear()
        preparedPages.clear()
        pendingRightIndex = null
        pendingInitialFocus = null
        focusBeforeClose = null
    }

    companion object {
        private const val STATE_CATEGORY = "settings_category"
        private const val STATE_SECTION = "settings_section"

        private val categories = listOf(
            SettingsCategory(R.id.section_playback, R.layout.luna_settings_page_playback, R.string.pref_general_header, R.drawable.ic_luna_playback, R.string.luna_page_playback_description, setOf(R.id.item_resume_mode, R.id.item_external_position, R.id.item_default_speed, R.id.item_auto_advance, R.id.item_episode_preload, R.id.item_skip_intro_mode, R.id.item_online_segment_search, R.id.item_auto_pip, R.id.item_buffer_mode, R.id.item_buffer_size)),
            SettingsCategory(R.id.section_ui, R.layout.luna_settings_page_ui, R.string.settings_cat_ui, R.drawable.ic_luna_interface, R.string.luna_page_ui_description, setOf(R.id.item_show_clock, R.id.item_buffer_display, R.id.item_track_change_info, R.id.item_control_buttons, R.id.item_show_index, R.id.item_pause_dim, R.id.item_osd_timeout, R.id.item_pause_dim_delay)),
            SettingsCategory(R.id.section_video, R.layout.luna_settings_page_video, R.string.settings_cat_video, R.drawable.ic_luna_video, R.string.luna_page_video_description, setOf(R.id.item_remember_zoom, R.id.item_default_resize_mode, R.id.item_default_zoom_scale, R.id.item_default_aspect_ratio, R.id.item_video_statistics, R.id.item_decoder, R.id.item_av1_throughput, R.id.item_dv, R.id.item_hdr10plus, R.id.item_tunneling, R.id.item_afr, R.id.item_afr_resolution, R.id.item_afr_fps_correction, R.id.item_afr_double_refresh, R.id.item_afr_skip_24, R.id.item_afr_pause, R.id.item_afr_skip_shorts)),
            SettingsCategory(R.id.section_audio, R.layout.luna_settings_page_audio, R.string.settings_cat_audio, R.drawable.ic_luna_audio, R.string.luna_page_audio_description, setOf(R.id.item_audio_lang, R.id.item_remember_audio, R.id.item_audio_priority, R.id.item_just_plus_dub_memory, R.id.item_clear_audio_memory, R.id.item_audio_decoder, R.id.item_hd_audio_iec, R.id.item_downmix, R.id.item_downmix_config, R.id.item_sound_leveling, R.id.item_boost, R.id.item_skip_silence)),
            SettingsCategory(R.id.section_subtitles, R.layout.luna_settings_page_subtitles, R.string.settings_cat_subtitles, R.drawable.ic_luna_subtitles, R.string.luna_page_subtitles_description, setOf(R.id.item_sub_lang, R.id.item_subtitle_auto, R.id.item_subtitle_memory, R.id.item_subtitle_strict_language, R.id.item_subtitle_style)),
            SettingsCategory(R.id.section_control, R.layout.luna_settings_page_control, R.string.settings_cat_control, R.drawable.ic_luna_remote, R.string.luna_page_control_description, setOf(R.id.item_up_action, R.id.item_down_action, R.id.item_ok_action, R.id.item_confirm_exit, R.id.item_seek_back, R.id.item_seek_forward, R.id.item_arrow_seek_mode, R.id.item_seek_acceleration, R.id.item_seek_first_arrow, R.id.item_live_mode, R.id.item_swipe_action, R.id.item_gesture_volume, R.id.item_back_button)),
            SettingsCategory(R.id.section_app, R.layout.luna_settings_page_app, R.string.pref_sec_app, R.drawable.ic_luna_application, R.string.luna_page_app_description, setOf(R.id.item_app_language, R.id.item_update, R.id.item_clear_cache, R.id.item_clear_history, R.id.item_reset_settings, R.id.item_diagnostics, R.id.item_about))
        )

        private fun initialCategory(saved: Bundle?, focusItemId: Int): Int {
            val savedSection = saved?.getInt(STATE_SECTION, View.NO_ID) ?: View.NO_ID
            val restored = categories.indexOfFirst { it.sectionId == savedSection }
            val focused = categories.indexOfFirst { focusItemId in it.focusIds }
            return when {
                savedSection == R.id.section_network -> 0
                restored >= 0 -> restored
                saved != null -> saved.getInt(STATE_CATEGORY).coerceIn(categories.indices)
                focused >= 0 -> focused
                else -> 0
            }
        }

        /** Shared selection policy: the early inflation and navigation must request the same page. */
        internal fun initialPageLayout(saved: Bundle?, focusItemId: Int): Int =
            categories[initialCategory(saved, focusItemId)].layoutRes
    }
}
