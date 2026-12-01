package com.lunaplayer.ui.controller

import android.app.Dialog
import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.doOnPreDraw
import androidx.recyclerview.widget.RecyclerView
import com.lunaplayer.R
import com.lunaplayer.model.MenuItem
import com.lunaplayer.ui.adapter.SideMenuAdapter

/** Окно быстрого меню: список, фокус, актуальность кликов и жизненный цикл. */
internal class PlaybackSideMenu {
    private var dialog: Dialog? = null
    private var adapter: SideMenuAdapter? = null
    private var items: List<MenuItem> = emptyList()
    private var generation = 0L

    val isShowing: Boolean get() = dialog?.isShowing == true

    fun updateItems(newItems: List<MenuItem>) {
        items = newItems
        adapter?.submitList(newItems)
    }

    /**
     * null в onItemSelected означает закрытие без выбора.
     * Колбэки и фокус относятся только к текущему поколению меню.
     */
    fun show(
        context: Context,
        title: String,
        newItems: List<MenuItem>,
        initialFocusId: String? = null,
        onItemLongClick: ((MenuItem) -> Unit)? = null,
        canDispatchDismiss: () -> Boolean,
        onDismiss: () -> Unit,
        onItemSelected: (MenuItem?) -> Unit
    ) {
        val token = ++generation
        val window = dialog ?: Dialog(context, R.style.Theme_App_SideMenuDialog).also {
            it.setContentView(R.layout.dialog_side_menu)
            it.setCanceledOnTouchOutside(true)
            it.window?.apply {
                setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setGravity(Gravity.END)
            }
            dialog = it
        }
        var isSelectionMade = false
        window.setOnDismissListener {
            if (token != generation || dialog !== window || !canDispatchDismiss()) return@setOnDismissListener
            onDismiss()
            if (!isSelectionMade) {
                onItemSelected(null)
            } else {
                adapter?.submitList(emptyList())
            }
        }

        window.findViewById<TextView>(R.id.menu_header).text = title
        val recycler = window.findViewById<RecyclerView>(R.id.menu_recycler)
        val onItemClick: (MenuItem) -> Unit = { item ->
            // DiffUtil может ещё показывать старый список. Не передаём его клики новому меню.
            if (token == generation && isCurrentItem(items, item)) {
                isSelectionMade = true
                onItemSelected(item)
            }
        }
        val menuAdapter = adapter ?: SideMenuAdapter(onItemClick).also {
            adapter = it
            recycler.adapter = it
        }
        menuAdapter.onItemClick = onItemClick
        menuAdapter.onItemLongClick = onItemLongClick?.let { handler ->
            { item: MenuItem ->
                if (token == generation && isCurrentItem(items, item)) handler(item)
            }
        }
        items = newItems
        menuAdapter.submitList(newItems) {
            recycler.post {
                if (token != generation || !isShowing) return@post
                val target = focusIndex(newItems, initialFocusId) ?: return@post
                recycler.scrollToPosition(target)
                // Wait for RecyclerView's actual layout, not a fixed 50 ms delay.
                recycler.doOnPreDraw {
                    if (token == generation && isShowing &&
                        adapter?.currentList?.getOrNull(target)?.id == newItems[target].id) {
                        recycler.findViewHolderForAdapterPosition(target)?.itemView?.requestFocus()
                    }
                }
            }
        }

        window.show()
        val metrics = context.resources.displayMetrics
        val menuWidth = (340 * metrics.density).toInt().coerceAtMost((metrics.widthPixels * 0.9f).toInt())
        window.window?.setLayout(menuWidth, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    fun dismiss() {
        dialog?.dismiss()
    }

    /** Закрытие при PiP и уничтожении экрана без возврата в подменю. */
    fun dismissSilently() {
        generation++
        val window = dialog
        dialog = null
        window?.setOnDismissListener(null)
        adapter?.apply {
            onItemClick = {}
            onItemLongClick = null
            submitList(emptyList())
        }
        window?.findViewById<RecyclerView>(R.id.menu_recycler)?.adapter = null
        adapter = null
        items = emptyList()
        window?.dismiss()
    }

    companion object {
        internal fun focusIndex(items: List<MenuItem>, initialFocusId: String?): Int? {
            if (items.isEmpty()) return null
            val explicit = items.indexOfFirst { it.id == initialFocusId }
            if (explicit >= 0) return explicit
            return items.indexOfFirst { it.isSelected }.takeIf { it >= 0 } ?: 0
        }

        internal fun isCurrentItem(items: List<MenuItem>, item: MenuItem): Boolean =
            items.any { it === item }
    }
}
