package com.lunaplayer.logic

import com.lunaplayer.model.MediaItem
import com.lunaplayer.viewmodel.PlaylistUiState

/** Навигация по снимку плейлиста. Не управляет Player, таймерами или сохранением позиции. */
internal object PlaylistNavigationLogic {
    fun indexItems(items: List<MediaItem>): List<MediaItem> =
        items.mapIndexed { index, item ->
            // Just+ already supplies absolute indices. Retain immutable items instead of cloning them.
            if (item.absoluteIndex == index) item else item.copy(absoluteIndex = index)
        }

    fun initialState(indexedItems: List<MediaItem>, startIndex: Int): PlaylistUiState {
        val groups = indexedItems.mapNotNull { it.group }.distinct()
        val startGroup = if (groups.isEmpty()) null else indexedItems.getOrNull(startIndex)?.group
        return PlaylistUiState(
            items = filterByGroup(indexedItems, startGroup),
            groupName = startGroup,
            availableGroups = groups
        )
    }

    private fun filterByGroup(items: List<MediaItem>, group: String?): List<MediaItem> =
        if (group == null) items else items.filter { it.group == group }

    fun selectGroup(state: PlaylistUiState, all: List<MediaItem>, group: String?): PlaylistUiState =
        state.copy(items = filterByGroup(all, group), groupName = group)

    /** null — группа «Все». Порядок групп остаётся порядком их появления в исходном списке. */
    fun cycleGroup(state: PlaylistUiState, direction: Int): String? {
        val options = listOf<String?>(null) + state.availableGroups
        val currentIndex = options.indexOf(state.groupName).coerceAtLeast(0)
        return options[wrappedIndex(currentIndex, direction, options.size)]
    }

    /** Для свайпа требуется текущий элемент в выбранной группе. */
    fun relativeItem(items: List<MediaItem>, playingId: String?, offset: Int): MediaItem? {
        if (items.isEmpty()) return null
        val currentIdx = items.indexOfFirst { it.uuid == playingId }
        if (currentIdx == -1) return null
        return items[wrappedIndex(currentIdx, offset, items.size)]
    }

    /** При выборе канала из другой группы сохраняем прежний отсчёт от первой строки. */
    fun zapTarget(items: List<MediaItem>, fromId: String?, direction: Int): MediaItem? {
        if (items.isEmpty()) return null
        val currentIdx = items.indexOfFirst { it.uuid == fromId }.coerceAtLeast(0)
        return items[wrappedIndex(currentIdx, direction, items.size)]
    }

    fun playingItem(items: List<MediaItem>, playingId: String, preferredIndex: Int): MediaItem? =
        // Обычно индекс совпадает. UUID остаётся обязательной проверкой и запасным поиском.
        items.getOrNull(preferredIndex)?.takeIf { it.uuid == playingId }
            ?: items.find { it.uuid == playingId }

    // Long защищает от переполнения; отрицательный шаг больше длины списка тоже безопасен.
    private fun wrappedIndex(index: Int, offset: Int, size: Int): Int {
        val value = (index.toLong() + offset) % size
        return ((value + size) % size).toInt()
    }
}
