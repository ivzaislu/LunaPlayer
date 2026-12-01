package com.lunaplayer.ui

import android.app.Dialog
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.lunaplayer.R
import com.lunaplayer.ui.adapter.ChoiceAdapter
import com.lunaplayer.ui.adapter.MultiChoiceAdapter
import kotlin.math.roundToInt

/** Диалоги Luna: выбор значения или сразу применяемые флажки. */
object ChoiceDialog {

    /** @param currentIndex отмеченный пункт, -1 — без отметки (фокус на первом пункте). */
    fun show(context: Context, title: String, items: List<String>, currentIndex: Int, onSelected: (Int) -> Unit): Dialog {
        val dialog = create(context, title, false)
        val recycler = dialog.findViewById<RecyclerView>(R.id.dialog_recycler_view)
        recycler.adapter = ChoiceAdapter(items, currentIndex) { idx ->
            if (dialog.isShowing) {
                // Сначала закрываем старое окно: обработчик может открыть следующий диалог.
                dialog.dismiss()
                onSelected(idx)
            }
        }
        showAndFocus(dialog, context, recycler, initialFocusIndex(items.size, currentIndex))
        return dialog
    }

    /** Флажки применяются сразу, в том числе при закрытии кнопкой или клавишей Назад. */
    fun showMulti(context: Context, title: String, items: List<String>, checked: BooleanArray, onChanged: (BooleanArray) -> Unit): Dialog {
        require(items.size == checked.size)
        val dialog = create(context, title, true)
        val recycler = dialog.findViewById<RecyclerView>(R.id.dialog_recycler_view)
        recycler.adapter = MultiChoiceAdapter(items, checked.copyOf(), onChanged)
        showAndFocus(dialog, context, recycler, initialFocusIndex(items.size, -1))
        return dialog
    }

    internal fun initialFocusIndex(count: Int, selected: Int): Int? =
        if (count <= 0) null else selected.takeIf { it in 0 until count } ?: 0

    private fun create(context: Context, title: String, multi: Boolean): Dialog {
        val dialog = Dialog(context, R.style.Theme_App_Dialog)
        dialog.setContentView(R.layout.dialog_list_choice)
        dialog.findViewById<TextView>(R.id.dialog_title).text = title
        dialog.findViewById<TextView>(R.id.choice_hint).setText(
            if (multi) R.string.luna_choice_multi_hint else R.string.luna_choice_single_hint
        )
        dialog.findViewById<ImageButton>(R.id.choice_close).setOnClickListener { dialog.dismiss() }
        dialog.findViewById<RecyclerView>(R.id.dialog_recycler_view).apply {
            layoutManager = LinearLayoutManager(context)
            // Без анимаций при открытии и перестановке фокуса.
            itemAnimator = null
        }
        return dialog
    }

    private fun showAndFocus(dialog: Dialog, context: Context, recycler: RecyclerView, index: Int?) {
        dialog.show()
        val metrics = context.resources.displayMetrics
        val width = (520 * metrics.density).roundToInt().coerceAtMost((metrics.widthPixels * 0.94f).toInt())
        val maxHeight = (metrics.heightPixels * 0.88f).toInt().coerceAtLeast(1)
        val root = dialog.findViewById<View>(R.id.choice_root)
        // Измеряем содержимое с ограничением высоты: шапка остаётся на экране, список прокручивается.
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST)
        )
        dialog.window?.apply {
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.55f)
            setLayout(width, root.measuredHeight.coerceIn(1, maxHeight))
        }

        if (index == null) {
            dialog.findViewById<ImageButton>(R.id.choice_close).requestFocus()
            return
        }
        recycler.post {
            if (!dialog.isShowing) return@post
            val manager = recycler.layoutManager as? LinearLayoutManager ?: return@post
            // Ждём фактическую раскладку, а не произвольную задержку 50 мс.
            recycler.doOnNextLayout {
                if (dialog.isShowing) recycler.findViewHolderForAdapterPosition(index)?.itemView?.requestFocus()
            }
            manager.scrollToPositionWithOffset(index, 0)
        }
    }
}
