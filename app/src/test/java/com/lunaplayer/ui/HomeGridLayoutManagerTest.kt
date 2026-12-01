package com.lunaplayer.ui

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h600dp-mdpi")
class HomeGridLayoutManagerTest {
    private class Rows : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = 3
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
            object : RecyclerView.ViewHolder(View(parent.context).apply {
                layoutParams = GridLayoutManager.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 60)
            }) {}
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
    }

    private fun layout(list: RecyclerView, width: Int) {
        list.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY)
        )
        list.layout(0, 0, width, 400)
    }

    @Test
    fun `rows ready before first measurement use two columns immediately`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val manager = HomeGridLayoutManager(activity) { true }
        val list = RecyclerView(activity).apply {
            layoutManager = manager
            itemAnimator = null
            adapter = Rows()
        }
        manager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = if (position == 0) manager.spanCount else 1
        }
        activity.setContentView(list)
        assertEquals(0, list.width)
        layout(list, 800)
        assertEquals(2, manager.spanCount)
        val header = requireNotNull(manager.findViewByPosition(0))
        val first = requireNotNull(manager.findViewByPosition(1))
        val second = requireNotNull(manager.findViewByPosition(2))
        assertEquals(800, header.width)
        assertEquals(first.top, second.top)
        assertEquals(400, first.width)
        assertEquals(400, second.width)
        assertTrue(second.left > first.left)
    }

    @Test
    fun `width changes and folder navigation update spans without a second data load`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        var home = true
        val rows = Rows()
        val manager = HomeGridLayoutManager(activity) { home }
        val list = RecyclerView(activity).apply {
            layoutManager = manager
            itemAnimator = null
            adapter = rows
        }
        activity.setContentView(list)
        layout(list, 800)
        assertEquals(2, manager.spanCount)
        layout(list, 1000)
        assertEquals(3, manager.spanCount)
        home = false
        rows.notifyDataSetChanged()
        layout(list, 1000)
        assertEquals(1, manager.spanCount)
        home = true
        rows.notifyDataSetChanged()
        layout(list, 1000)
        assertEquals(3, manager.spanCount)
        layout(list, 500)
        assertEquals(1, manager.spanCount)
    }
}
