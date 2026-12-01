package com.lunaplayer.ui.widget

import android.view.View
import android.view.ViewGroup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class LunaSettingsPageTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()

    private fun child(page: LunaSettingsPage, focusable: Boolean = true, height: Int = 40): View =
        View(context).apply {
            isFocusable = focusable
            page.addView(this, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(height)))
        }

    private fun layout(page: LunaSettingsPage, width: Int) {
        page.measure(
            View.MeasureSpec.makeMeasureSpec(dp(width), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        page.layout(0, 0, page.measuredWidth, page.measuredHeight)
    }

    @Test
    fun `wide page pairs cards and headers span all columns`() {
        val page = LunaSettingsPage(context)
        val header = child(page, false)
        val first = child(page)
        val second = child(page, height = 60)
        val next = child(page, false)
        layout(page, 680)
        assertEquals(dp(680), header.width)
        assertEquals(first.top, second.top)
        assertTrue(second.left > first.right)
        assertEquals(first.height, second.height)
        assertEquals(first.bottom, next.top)
        assertEquals(dp(680), next.width)
    }

    @Test
    fun `compact page uses one column and hidden cards leave no space`() {
        val page = LunaSettingsPage(context)
        val first = child(page)
        child(page).visibility = View.GONE
        val last = child(page)
        layout(page, 400)
        assertEquals(dp(400), first.width)
        assertEquals(first.bottom, last.top)
        assertEquals(dp(400), last.width)
    }
}
