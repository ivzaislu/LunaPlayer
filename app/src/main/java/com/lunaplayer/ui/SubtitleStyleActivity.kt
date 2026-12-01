package com.lunaplayer.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.text.Cue
import androidx.media3.ui.SubtitleView
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.model.SubtitleStyle
import com.lunaplayer.ui.SubtitleStyleOptions.Choice

/**
 * Настройка стиля субтитров с предпросмотром.
 * Пульт: Влево/Вправо меняют значение, OK открывает список значений. Изменения сохраняются сразу.
 */
class SubtitleStyleActivity : AppCompatActivity() {

    /**
     * Настройка стиля: варианты значений, текущий индекс в стиле и новый стиль по индексу.
     * @param cyclic перебор по кругу (цвета, шрифты) или с остановкой на краях (размеры, отступы)
     */
    private class StyleOption(
        val titleRes: Int,
        val choices: List<Choice<*>>,
        val cyclic: Boolean,
        val indexIn: (SubtitleStyle) -> Int,
        val applyTo: (SubtitleStyle, Int) -> SubtitleStyle
    ) {
        lateinit var valueView: TextView
        lateinit var swatch: View
        lateinit var previous: ImageView
        lateinit var next: ImageView
    }

    private lateinit var repository: SettingsRepository
    private lateinit var preview: SubtitleView
    private var style = SubtitleStyle()
    private var previewMode = 0
    private lateinit var previewModeValue: TextView
    private val previewBackgrounds = listOf(
        R.drawable.bg_subtitle_preview,
        R.drawable.bg_luna_subtitle_dark,
        R.drawable.bg_luna_subtitle_light
    )
    private val previewLabels = listOf(
        R.string.luna_sub_preview_mixed,
        R.string.luna_sub_preview_dark,
        R.string.luna_sub_preview_light
    )

    private val options = listOf(
        StyleOption(R.string.sub_opt_font, SubtitleStyleOptions.FONTS, true,
            { it.font.coerceIn(SubtitleStyleOptions.FONTS.indices) },
            { s, i -> s.copy(font = i) }),
        StyleOption(R.string.sub_opt_size, SubtitleStyleOptions.SIZES, false,
            { SubtitleStyleOptions.indexOf(SubtitleStyleOptions.SIZES, it.sizePercent) },
            { s, i -> s.copy(sizePercent = SubtitleStyleOptions.SIZES[i].value) }),
        StyleOption(R.string.sub_opt_color, SubtitleStyleOptions.TEXT_COLORS, true,
            { SubtitleStyleOptions.indexOf(SubtitleStyleOptions.TEXT_COLORS, it.textColor) },
            { s, i -> s.copy(textColor = SubtitleStyleOptions.TEXT_COLORS[i].value) }),
        StyleOption(R.string.sub_opt_background, SubtitleStyleOptions.BACKGROUNDS, true,
            { SubtitleStyleOptions.indexOf(SubtitleStyleOptions.BACKGROUNDS, it.backgroundColor) },
            { s, i -> s.copy(backgroundColor = SubtitleStyleOptions.BACKGROUNDS[i].value) }),
        StyleOption(R.string.sub_opt_edge, SubtitleStyleOptions.EDGE_TYPES, true,
            { SubtitleStyleOptions.indexOf(SubtitleStyleOptions.EDGE_TYPES, it.edgeType) },
            { s, i -> s.copy(edgeType = SubtitleStyleOptions.EDGE_TYPES[i].value) }),
        StyleOption(R.string.sub_opt_edge_color, SubtitleStyleOptions.EDGE_COLORS, true,
            { SubtitleStyleOptions.indexOf(SubtitleStyleOptions.EDGE_COLORS, it.edgeColor) },
            { s, i -> s.copy(edgeColor = SubtitleStyleOptions.EDGE_COLORS[i].value) }),
        StyleOption(R.string.sub_opt_position, SubtitleStyleOptions.BOTTOM_OFFSETS, false,
            { SubtitleStyleOptions.indexOf(SubtitleStyleOptions.BOTTOM_OFFSETS, it.bottomPercent) },
            { s, i -> s.copy(bottomPercent = SubtitleStyleOptions.BOTTOM_OFFSETS[i].value) }),
        StyleOption(R.string.sub_opt_embedded, SubtitleStyleOptions.EMBEDDED, true,
            { SubtitleStyleOptions.indexOf(SubtitleStyleOptions.EMBEDDED, it.applyEmbedded) },
            { s, i -> s.copy(applyEmbedded = SubtitleStyleOptions.EMBEDDED[i].value) })
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_subtitle_style)

        repository = SettingsRepository.getInstance(this)
        style = repository.getSubtitleStyle()
        previewMode = (savedInstanceState?.getInt(STATE_PREVIEW_MODE) ?: 0).coerceIn(previewBackgrounds.indices)

        preview = findViewById(R.id.subtitle_preview)
        preview.setCues(listOf(Cue.Builder().setText(getString(R.string.sub_preview_text)).build()))

        findViewById<View>(R.id.btn_close).setOnClickListener { finish() }

        val container = findViewById<LinearLayout>(R.id.subtitle_options)
        options.forEach { option -> container.addView(createOptionRow(container, option)) }
        container.addView(createPreviewModeRow(container))
        container.addView(createResetRow(container))

        updateAll()
        updatePreviewMode()
        container.getChildAt(0).requestFocus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_PREVIEW_MODE, previewMode)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val close = findViewById<View>(R.id.btn_close)
            val first = findViewById<LinearLayout>(R.id.subtitle_options).getChildAt(0)
            // Вверх с первой настройки - на кнопку закрытия, Вниз/Влево с нее - обратно
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && currentFocus === first) {
                close.requestFocus()
                return true
            }
            if ((event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN || event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) &&
                currentFocus === close
            ) {
                first.requestFocus()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun createOptionRow(container: LinearLayout, option: StyleOption): View {
        val row = layoutInflater.inflate(R.layout.item_subtitle_option, container, false)
        row.findViewById<TextView>(R.id.option_title).setText(option.titleRes)
        option.valueView = row.findViewById(R.id.option_value)
        option.swatch = row.findViewById(R.id.option_swatch)
        option.previous = row.findViewById(R.id.option_prev)
        option.next = row.findViewById(R.id.option_next)

        row.setOnClickListener { showChoices(option) }
        option.previous.setOnClickListener { step(option, -1) }
        option.next.setOnClickListener { step(option, 1) }
        row.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { step(option, -1); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { step(option, 1); true }
                else -> false
            }
        }
        return row
    }

    /** Фон предпросмотра не записывается в глобальные настройки. */
    private fun createPreviewModeRow(container: LinearLayout): View {
        val row = layoutInflater.inflate(R.layout.item_subtitle_option, container, false)
        row.findViewById<TextView>(R.id.option_title).setText(R.string.luna_sub_preview_background)
        previewModeValue = row.findViewById(R.id.option_value)

        fun move(direction: Int) {
            previewMode = (previewMode + direction + previewBackgrounds.size) % previewBackgrounds.size
            updatePreviewMode()
        }
        row.setOnClickListener {
            ChoiceDialog.show(this, getString(R.string.luna_sub_preview_background),
                previewLabels.map { getString(it) }, previewMode) { index ->
                previewMode = index
                updatePreviewMode()
            }
        }
        row.findViewById<ImageView>(R.id.option_prev).setOnClickListener { move(-1) }
        row.findViewById<ImageView>(R.id.option_next).setOnClickListener { move(1) }
        row.setOnKeyListener { _, key, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (key) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { move(-1); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { move(1); true }
                else -> false
            }
        }
        return row
    }

    private fun updatePreviewMode() {
        findViewById<View>(R.id.subtitle_preview_frame).setBackgroundResource(previewBackgrounds[previewMode])
        previewModeValue.setText(previewLabels[previewMode])
    }

    private fun createResetRow(container: LinearLayout): View {
        val row = layoutInflater.inflate(R.layout.item_subtitle_option, container, false)
        row.findViewById<TextView>(R.id.option_title).setText(R.string.sub_opt_reset)
        row.findViewById<View>(R.id.option_value_row).visibility = View.GONE
        row.setBackgroundResource(R.drawable.bg_luna_dashboard_danger)
        row.setOnClickListener { updateStyle(SubtitleStyle()) }
        return row
    }

    private fun step(option: StyleOption, direction: Int) {
        val size = option.choices.size
        val current = option.indexIn(style)
        val next = if (option.cyclic) (current + direction + size) % size else (current + direction).coerceIn(0, size - 1)
        if (next != current) updateStyle(option.applyTo(style, next))
    }

    private fun showChoices(option: StyleOption) {
        val labels = option.choices.map { it.label(this) }
        ChoiceDialog.show(this, getString(option.titleRes), labels, option.indexIn(style)) { index ->
            updateStyle(option.applyTo(style, index))
        }
    }

    private fun updateStyle(newStyle: SubtitleStyle) {
        style = newStyle
        repository.setSubtitleStyle(style)
        updateAll()
    }

    private fun updateAll() {
        options.forEach { option ->
            val index = option.indexIn(style)
            option.valueView.text = option.choices[index].label(this)
            option.previous.isEnabled = option.cyclic || index > 0
            option.next.isEnabled = option.cyclic || index < option.choices.lastIndex
            option.previous.alpha = if (option.previous.isEnabled) 1f else 0.35f
            option.next.alpha = if (option.next.isEnabled) 1f else 0.35f
            val color = when (option.titleRes) {
                R.string.sub_opt_color -> style.textColor
                R.string.sub_opt_background -> style.backgroundColor
                R.string.sub_opt_edge_color -> style.edgeColor
                else -> null
            }
            option.swatch.visibility = if (color == null) View.GONE else View.VISIBLE
            if (color != null) {
                val density = resources.displayMetrics.density
                option.swatch.background = GradientDrawable().apply {
                    setColor(color)
                    cornerRadius = 6 * density
                    setStroke(density.toInt().coerceAtLeast(1), Color.LTGRAY)
                }
            }
        }
        SubtitleStyleOptions.apply(preview, style)
    }

    private companion object {
        const val STATE_PREVIEW_MODE = "subtitle_preview_mode"
    }
}
