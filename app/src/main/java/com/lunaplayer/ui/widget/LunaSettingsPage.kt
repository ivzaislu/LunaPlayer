package com.lunaplayer.ui.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import kotlin.math.roundToInt

/**
 * Страница настроек: две колонки при достаточной ширине контента, иначе одна.
 * Карточки остаются прямыми потомками страницы для навигации и сохранения фокуса.
 * Заголовки занимают всю ширину, скрытые настройки не оставляют пустых ячеек.
 */
class LunaSettingsPage @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ViewGroup(context, attrs, defStyleAttr) {

    private data class Cell(val view: View, val left: Int, val top: Int)
    private data class Slot(val view: View, val left: Int, val width: Int, val margins: MarginLayoutParams)
    private val cells = mutableListOf<Cell>()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    override fun generateDefaultLayoutParams(): LayoutParams =
        MarginLayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)

    override fun generateLayoutParams(attrs: AttributeSet?): LayoutParams =
        MarginLayoutParams(context, attrs)

    override fun generateLayoutParams(p: LayoutParams): LayoutParams = MarginLayoutParams(p)

    override fun checkLayoutParams(p: LayoutParams): Boolean = p is MarginLayoutParams

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED)
            maxOf(suggestedMinimumWidth, dp(320)) else MeasureSpec.getSize(widthMeasureSpec)
        val available = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val twoColumns = available >= dp(620) && resources.configuration.fontScale <= 1.3f
        val gap = if (twoColumns) dp(12) else 0
        val firstWidth = if (twoColumns) (available - gap) / 2 else available
        val row = mutableListOf<Slot>()
        cells.clear()
        var y = paddingTop

        fun measureRow() {
            if (row.isEmpty()) return
            val rowHeight = row.maxOf { it.view.measuredHeight + it.margins.topMargin + it.margins.bottomMargin }
            // Одинаковая высота соседних карточек, даже если описание одной длиннее.
            for (slot in row) {
                val childHeight = (rowHeight - slot.margins.topMargin - slot.margins.bottomMargin).coerceAtLeast(0)
                if (slot.view.measuredHeight != childHeight) {
                    slot.view.measure(
                        MeasureSpec.makeMeasureSpec(slot.width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(childHeight, MeasureSpec.EXACTLY)
                    )
                }
                cells.add(Cell(slot.view, slot.left, y + slot.margins.topMargin))
            }
            y += rowHeight
            row.clear()
        }

        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == View.GONE) continue
            val fullWidth = !twoColumns || !child.isFocusable
            if (fullWidth) measureRow()
            val offset = if (row.isEmpty()) 0 else firstWidth + gap
            val slotWidth = if (fullWidth) available else if (row.isEmpty()) firstWidth else available - offset
            val margins = child.layoutParams as MarginLayoutParams
            margins.resolveLayoutDirection(layoutDirection)
            val childWidth = (slotWidth - margins.leftMargin - margins.rightMargin).coerceAtLeast(0)
            val left = if (layoutDirection == View.LAYOUT_DIRECTION_RTL)
                width - paddingRight - offset - slotWidth + margins.leftMargin
            else paddingLeft + offset + margins.leftMargin
            val childHeightSpec = if (margins.height >= 0)
                MeasureSpec.makeMeasureSpec(margins.height, MeasureSpec.EXACTLY)
            else MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            child.measure(MeasureSpec.makeMeasureSpec(childWidth, MeasureSpec.EXACTLY), childHeightSpec)
            row.add(Slot(child, left, childWidth, margins))
            if (fullWidth || row.size == 2) measureRow()
        }
        measureRow()
        setMeasuredDimension(
            resolveSize(width, widthMeasureSpec),
            resolveSize(maxOf(suggestedMinimumHeight, y + paddingBottom), heightMeasureSpec)
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        for (cell in cells) {
            cell.view.layout(
                cell.left, cell.top,
                cell.left + cell.view.measuredWidth, cell.top + cell.view.measuredHeight
            )
        }
    }
}
