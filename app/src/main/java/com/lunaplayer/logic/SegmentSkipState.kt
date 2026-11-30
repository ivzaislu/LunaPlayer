package com.lunaplayer.logic

/** Защита от повторного автоматического пропуска после возврата. */
internal class SegmentSkipState {
    private var itemId: String? = null
    private val acted = mutableSetOf<JustPlusSegments.Segment>()
    fun enter(id: String?) {
        if (itemId != id) {
            itemId = id
            acted.clear()
        }
    }
    fun canAutoSkip(segment: JustPlusSegments.Segment): Boolean = segment !in acted
    fun markSkipped(segment: JustPlusSegments.Segment) { acted.add(segment) }
    fun reset() { itemId = null; acted.clear() }
}
