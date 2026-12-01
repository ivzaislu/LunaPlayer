package com.lunaplayer.logic

import android.content.Context
import com.lunaplayer.R
import com.lunaplayer.model.HistoryEntry
import com.lunaplayer.model.LibraryRow
import com.lunaplayer.model.LibraryRowType
import com.lunaplayer.model.SavedPlaylist
import com.lunaplayer.model.SmbServer
import com.lunaplayer.utils.StorageRoot

/** Формирует строки главной медиатеки из снимка данных, без дисковых и сетевых запросов. */
internal object HomeRowsLogic {
    /** Initial snapshot represents a collapsed home while the first DLNA search is running. */
    fun canReuseInitialRows(preparedAllFilesAccess: Boolean?, allFilesAccess: Boolean,
                            historyExpanded: Boolean, dlnaServers: List<DlnaServer>, dlnaSearching: Boolean): Boolean =
        preparedAllFilesAccess == allFilesAccess && !historyExpanded && dlnaServers.isEmpty() && dlnaSearching

    fun build(
        context: Context,
        history: List<HistoryEntry>,
        historyExpanded: Boolean,
        playlists: List<SavedPlaylist>,
        hasAllFilesAccess: Boolean,
        roots: List<StorageRoot>,
        smbServers: List<SmbServer>,
        dlnaServers: List<DlnaServer>,
        dlnaSearching: Boolean
    ): List<LibraryRow> {
        val result = mutableListOf<LibraryRow>()

        if (history.isNotEmpty()) {
            result.add(LibraryRow(LibraryRowType.HEADER, context.getString(R.string.home_continue), "", ""))
            val visible = if (historyExpanded) history else history.take(HomeLogic.HISTORY_PREVIEW)
            visible.forEach { entry ->
                val progress = HomeLogic.progressLabel(entry.positionMs, entry.durationMs)
                val details = listOf(entry.sourceName, progress).filter { it.isNotEmpty() }.joinToString(" · ")
                result.add(LibraryRow(LibraryRowType.HISTORY, entry.title, details, entry.key, entry))
            }
            if (history.size > HomeLogic.HISTORY_PREVIEW) {
                val title = if (historyExpanded) context.getString(R.string.home_history_collapse)
                else context.getString(R.string.home_history_all, history.size)
                result.add(LibraryRow(LibraryRowType.HISTORY_TOGGLE, title, "", "history_toggle"))
            }
        }

        result.add(LibraryRow(LibraryRowType.HEADER, context.getString(R.string.home_playlists), "", ""))
        playlists.forEach { playlist ->
            result.add(LibraryRow(LibraryRowType.SAVED_PLAYLIST, playlist.name, playlist.url, "playlist:${playlist.id}", playlist))
        }
        result.add(LibraryRow(LibraryRowType.ADD_PLAYLIST, context.getString(R.string.home_playlist_add), context.getString(R.string.home_playlist_add_desc), "playlist_add"))

        result.add(LibraryRow(LibraryRowType.HEADER, context.getString(R.string.home_devices), "", ""))
        if (!hasAllFilesAccess) {
            result.add(LibraryRow(LibraryRowType.ACCESS, context.getString(R.string.files_all_access_title), context.getString(R.string.files_all_access_desc), "access"))
        }
        roots.forEach { result.add(LibraryRow(LibraryRowType.STORAGE, it.title, it.path, it.path)) }

        result.add(LibraryRow(LibraryRowType.HEADER, context.getString(R.string.home_network), "", ""))
        smbServers.forEach { server ->
            result.add(LibraryRow(LibraryRowType.SMB_SERVER, server.name, server.address, "smb_server:${server.id}", server))
        }
        result.add(LibraryRow(LibraryRowType.ADD_SMB, context.getString(R.string.home_smb_add), context.getString(R.string.home_smb_add_desc), "smb_add"))
        dlnaServers.forEach { server ->
            result.add(LibraryRow(LibraryRowType.DLNA_SERVER, server.name, context.getString(R.string.home_dlna_server), "dlna_server:${server.controlUrl}", server))
        }
        val searchTitle = when {
            dlnaSearching -> context.getString(R.string.home_dlna_searching)
            dlnaServers.isEmpty() -> context.getString(R.string.home_dlna_not_found)
            else -> context.getString(R.string.home_dlna_search_again)
        }
        result.add(LibraryRow(LibraryRowType.DLNA_SEARCH, searchTitle, context.getString(R.string.home_dlna_search_desc), "dlna_search"))
        return result
    }
}
