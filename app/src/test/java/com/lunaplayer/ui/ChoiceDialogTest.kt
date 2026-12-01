package com.lunaplayer.ui

import org.junit.Assert.*
import org.junit.Test

class ChoiceDialogTest {
    @Test
    fun `focus starts on current value or first available option`() {
        assertEquals(2, ChoiceDialog.initialFocusIndex(4, 2))
        assertEquals(0, ChoiceDialog.initialFocusIndex(4, -1))
        assertEquals(0, ChoiceDialog.initialFocusIndex(4, 9))
        assertNull(ChoiceDialog.initialFocusIndex(0, 0))
    }
}
