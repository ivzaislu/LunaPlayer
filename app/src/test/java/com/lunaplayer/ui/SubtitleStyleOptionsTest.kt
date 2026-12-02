package com.lunaplayer.ui

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SubtitleStyleOptionsTest {
    @Test
    fun `simple editor offers only common choices for default style`() {
        assertEquals(listOf(80, 100, 130), SubtitleStyleOptions.editorSizes(100).map { it.value })
        assertEquals(listOf(Color.WHITE, 0xFFFFEB3B.toInt()),
            SubtitleStyleOptions.editorColors(Color.WHITE).map { it.value })
        assertEquals(listOf(Color.TRANSPARENT, 0x80000000.toInt(), Color.BLACK),
            SubtitleStyleOptions.editorBackgrounds(Color.BLACK).map { it.value })
        assertEquals(listOf(2, 8, 15), SubtitleStyleOptions.editorPositions(8).map { it.value })
    }

    @Test
    fun `previous custom values remain selectable without migration`() {
        assertEquals(listOf(80, 100, 120, 130), SubtitleStyleOptions.editorSizes(120).map { it.value })
        assertEquals(listOf(Color.WHITE, 0xFFFFEB3B.toInt(), Color.RED),
            SubtitleStyleOptions.editorColors(Color.RED).map { it.value })
        assertEquals(listOf(Color.TRANSPARENT, 0x80000000.toInt(), Color.BLACK, 0x40000000),
            SubtitleStyleOptions.editorBackgrounds(0x40000000).map { it.value })
        assertEquals(listOf(2, 5, 8, 15), SubtitleStyleOptions.editorPositions(5).map { it.value })
    }
}
