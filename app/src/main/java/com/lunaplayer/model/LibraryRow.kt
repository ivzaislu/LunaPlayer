package com.lunaplayer.model

/** Типы строк медиатеки: один контракт для главного экрана и папок. */
internal enum class LibraryRowType {
    HEADER, HISTORY, HISTORY_TOGGLE, SAVED_PLAYLIST, ADD_PLAYLIST, ACCESS, STORAGE,
    DLNA_SERVER, DLNA_SEARCH, SMB_SERVER, ADD_SMB, PARENT, DIR, VIDEO, PLAYLIST, DLNA_FOLDER, DLNA_VIDEO,
    SMB_DIR, SMB_VIDEO
}

internal data class LibraryRow(
    val type: LibraryRowType,
    val title: String,
    val details: String,
    val path: String,
    val data: Any? = null
)
