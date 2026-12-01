package com.lunaplayer.ui

import android.Manifest
import com.lunaplayer.utils.startupTrace
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import android.provider.Settings
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.doOnNextLayout
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.logic.DlnaEntry
import com.lunaplayer.logic.DlnaLogic
import com.lunaplayer.logic.DlnaServer
import com.lunaplayer.logic.FileBrowserLogic
import com.lunaplayer.logic.FileEntry
import com.lunaplayer.logic.HomeLogic
import com.lunaplayer.logic.HomeRowsLogic
import com.lunaplayer.logic.SmbAddress
import com.lunaplayer.logic.SmbLogic
import com.lunaplayer.model.HistoryEntry
import com.lunaplayer.model.HistorySource
import com.lunaplayer.model.LibraryRow as Row
import com.lunaplayer.model.LibraryRowType as RowType
import com.lunaplayer.model.SavedPlaylist
import com.lunaplayer.model.SmbServer
import com.lunaplayer.player.DlnaClient
import com.lunaplayer.player.SmbConnections
import com.lunaplayer.utils.IntentUtils
import com.lunaplayer.utils.StorageRoot
import com.lunaplayer.utils.StorageRoots
import java.io.File
import java.util.UUID

/**
 * Стартовый экран и встроенный браузер. На главном экране: "Продолжить просмотр" (история по
 * источникам), плейлисты по ссылке, хранилища (внутренняя память, SD-карты, USB-диски) и медиасерверы DLNA.
 * Локальные видео плеер получает обычным путем (file://), поэтому перемотка работает всегда,
 * а субтитры рядом с видео находятся автоматически. Видео из папки открываются плейлистом.
 */
class FileBrowserActivity : AppCompatActivity() {

    /** Где мы: главный экран, локальная папка или папка медиасервера. */
    private sealed class Location {
        object Home : Location()
        data class Local(val path: String) : Location()
        data class Dlna(val server: DlnaServer, val objectId: String, val title: String, val parent: Dlna?) : Location()
        data class Smb(val server: SmbServer, val address: SmbAddress) : Location()
    }

    private lateinit var repository: SettingsRepository
    private lateinit var dlnaClient: DlnaClient
    private lateinit var header: TextView
    private lateinit var settingsButton: ImageButton
    private lateinit var appIcon: ImageView
    private lateinit var pathView: TextView
    private lateinit var emptyView: TextView
    private lateinit var progress: ProgressBar
    private lateinit var list: RecyclerView
    private lateinit var gridManager: GridLayoutManager
    private var displayedHome = true
    private val adapter = FileAdapter()

    private var roots: List<StorageRoot> = emptyList()
    private var location: Location = Location.Home
    private var rows: List<Row> = emptyList()
    private var loadJob: Job? = null
    private var initialHome: Deferred<Pair<List<StorageRoot>, List<Row>>>? = null
    private var initialHomeAllFilesAccess: Boolean? = null
    private var activityCreatedAt = 0L
    // Ждем возврата из экрана "Доступ ко всем файлам", чтобы обновить список
    private var waitingForAllFilesAccess = false
    // История развернута целиком (иначе первые HISTORY_PREVIEW записей)
    private var historyExpanded = false
    private var started = false
    private var hasResumed = false

    // Медиасерверы DLNA: ищутся один раз при открытии экрана (и по "Искать снова")
    private var dlnaServers: List<DlnaServer> = emptyList()
    private var dlnaSearching = false
    // Имена файлов открытой сетевой папки SMB: из них берутся субтитры рядом с видео
    private var smbFileNames: List<String> = emptyList()

    private val sizeUnits by lazy { resources.getStringArray(R.array.file_size_units).toList() }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(this, R.string.files_permission_denied, Toast.LENGTH_LONG).show()
        openInitial()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val createdAt = SystemClock.elapsedRealtime()
        activityCreatedAt = createdAt
        super.onCreate(savedInstanceState)
        // Иконка приложения при видео в окне PiP: возвращаем видео на весь экран, стартовый экран не показываем
        if (savedInstanceState == null && intent?.action == Intent.ACTION_MAIN && PlayerActivity.restorePictureInPicture()) {
            finish()
            return
        }
        val canRead = hasReadPermission()
        // Prepare the complete initial searching-state snapshot, not only storage roots,
        // concurrently with the screen inflation. No Views are touched by this worker.
        if (canRead) {
            val allFilesAccess = hasAllFilesAccess()
            initialHomeAllFilesAccess = allFilesAccess
            initialHome = lifecycleScope.async(Dispatchers.IO) {
                val repo = SettingsRepository.getInstance(applicationContext)
                val discovered = startupTrace("home.initialRoots") { StorageRoots.list(this@FileBrowserActivity) }
                val preparedRows = startupTrace("home.initialRows") {
                    rootRows(discovered, repo, false, emptyList(), true, allFilesAccess)
                }
                discovered to preparedRows
            }
        }
        startupTrace("home.inflate") { setContentView(R.layout.activity_file_browser) }
        window.decorView.doOnPreDraw {
            Log.i("LunaStartup", "home.firstPreDraw: totalMs=${SystemClock.elapsedRealtime() - createdAt}")
        }
        repository = startupTrace("home.repository") { SettingsRepository.getInstance(this) }
        dlnaClient = startupTrace("home.dlnaClient") { DlnaClient(this) }
        SmbConnections.init(this)

        header = findViewById(R.id.files_header)
        pathView = findViewById(R.id.files_path)
        emptyView = findViewById(R.id.files_empty)
        progress = findViewById(R.id.files_progress)
        list = findViewById(R.id.files_list)
        gridManager = HomeGridLayoutManager(this) { displayedHome }.apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int = when (rows.getOrNull(position)?.type) {
                    RowType.HEADER, RowType.HISTORY_TOGGLE, RowType.ACCESS -> spanCount
                    else -> 1
                }
            }
        }
        list.layoutManager = gridManager
        list.adapter = adapter
        list.itemAnimator = null

        settingsButton = findViewById(R.id.btn_files_settings)
        settingsButton.setOnClickListener {
            startActivity(Intent(this, GlobalSettingsActivity::class.java))
        }
        findViewById<ImageButton>(R.id.btn_files_close).setOnClickListener { finish() }
        appIcon = findViewById(R.id.files_app_icon)

        // Назад - на уровень выше, с главного экрана - выход
        onBackPressedDispatcher.addCallback(this) {
            when (val current = location) {
                Location.Home -> finish()
                is Location.Local -> open(parentOf(current.path), focusPath = current.path)
                is Location.Dlna -> open(current.parent ?: Location.Home, focusPath = dlnaKey(current))
                is Location.Smb -> open(smbParent(current), focusPath = smbKey(current))
            }
        }

        if (canRead) openInitial() else permissionLauncher.launch(readPermission())
    }

    override fun onResume() {
        super.onResume()
        val firstResume = !hasResumed
        hasResumed = true
        if (waitingForAllFilesAccess) {
            waitingForAllFilesAccess = false
            open(location)
        } else if (!firstResume && started && location == Location.Home) {
            // Возврат из плеера: история обновилась
            open(Location.Home, focusPath = focusedPath())
        }
    }

    /**
     * Вверх с верхней строки списка (выше только заголовки разделов) - сразу на кнопку настроек.
     * Иначе RecyclerView ищет фокус выше, не находит его среди заголовков и дергает прокрутку.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            val focused = currentFocus
            val item = focused?.let { list.findContainingItemView(it) }
            val position = item?.let { list.getChildAdapterPosition(it) } ?: RecyclerView.NO_POSITION
            val first = rows.indexOfFirst { it.type != RowType.HEADER }
            if (position in rows.indices && first >= 0 &&
                gridManager.spanSizeLookup.getSpanGroupIndex(position, gridManager.spanCount) ==
                gridManager.spanSizeLookup.getSpanGroupIndex(first, gridManager.spanCount)) {
                list.scrollToPosition(0)
                settingsButton.requestFocus()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ==================== РАЗРЕШЕНИЯ ====================

    private fun readPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_VIDEO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    private fun hasReadPermission(): Boolean =
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()) ||
                ContextCompat.checkSelfPermission(this, readPermission()) == PackageManager.PERMISSION_GRANTED

    // Android 11+: без "доступа ко всем файлам" система показывает только медиафайлы, субтитры не видны
    private fun requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val intents = listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        )
        for (intent in intents) {
            try {
                startActivity(intent)
                waitingForAllFilesAccess = true
                return
            } catch (_: ActivityNotFoundException) {
                // На части ТВ-прошивок такого экрана нет - пробуем следующий
            }
        }
        Toast.makeText(this, R.string.files_all_access_unavailable, Toast.LENGTH_LONG).show()
    }

    // ==================== НАВИГАЦИЯ ====================

    private fun openInitial() {
        started = true
        // Discovery already opens Home with its searching state; do not start a second load.
        if (dlnaSearching) open(Location.Home) else searchDlna()
    }

    // Путь строки под фокусом, чтобы вернуть на нее фокус после обновления списка
    private fun focusedPath(): String? {
        val view = list.focusedChild ?: return null
        return rows.getOrNull(list.getChildAdapterPosition(view))?.path
    }

    private fun isRoot(path: String) = roots.any { it.path == path }

    // Выше корня хранилища - главный экран
    private fun parentOf(path: String): Location {
        if (isRoot(path)) return Location.Home
        val parent = File(path).parent?.takeIf { parent -> roots.any { parent.startsWith(it.path) } }
        return if (parent != null) Location.Local(parent) else Location.Home
    }

    private fun dlnaKey(location: Location.Dlna) = "dlna:${location.server.controlUrl}#${location.objectId}"

    private fun smbKey(location: Location.Smb) = SmbConnections.uriOf(location.address).toString()

    // Выше папки, указанной в адресе сетевой папки, - главный экран
    private fun smbParent(location: Location.Smb): Location {
        val base = SmbLogic.parseAddress(location.server.address)?.path.orEmpty()
        if (location.address.path.length <= base.length) return Location.Home
        return location.copy(address = location.address.copy(path = SmbLogic.parentPath(location.address.path)))
    }

    private fun open(target: Location, focusPath: String? = null) {
        val requestedAt = SystemClock.elapsedRealtime()
        location = target
        header.text = when (target) {
            Location.Home -> getString(R.string.app_name)
            is Location.Local -> roots.firstOrNull { it.path == target.path }?.title ?: File(target.path).name
            is Location.Dlna -> target.title
            is Location.Smb -> target.address.path.substringAfterLast('/').ifEmpty { target.server.name }
        }
        pathView.text = when (target) {
            Location.Home -> getString(R.string.luna_home_description)
            is Location.Local -> target.path
            is Location.Dlna -> target.server.name
            is Location.Smb -> SmbLogic.format(target.address)
        }
        pathView.isVisible = true
        appIcon.isVisible = target == Location.Home
        progress.isVisible = true
        emptyView.isVisible = false

        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            val newRows = when (target) {
                Location.Home -> {
                    // StorageManager and /storage enumeration can block on slow/removable media.
                    // Publish both roots and their corresponding rows together on the UI thread.
                    val prepared = initialHome.also { initialHome = null }
                    val preparedAccess = initialHomeAllFilesAccess.also { initialHomeAllFilesAccess = null }
                    val expanded = historyExpanded
                    val servers = dlnaServers
                    val searching = dlnaSearching
                    val allFilesAccess = hasAllFilesAccess()
                    val (newRoots, homeRows) = if (prepared != null && HomeRowsLogic.canReuseInitialRows(
                            preparedAccess, allFilesAccess, expanded, servers, searching)) {
                        val waitingAt = SystemClock.elapsedRealtime()
                        prepared.await().also {
                            Log.i("LunaStartup", "home.initialRowsAwait: ms=${SystemClock.elapsedRealtime() - waitingAt}")
                        }
                    } else {
                        prepared?.cancel()
                        withContext(Dispatchers.IO) {
                            val discoveredRoots = StorageRoots.list(this@FileBrowserActivity)
                            discoveredRoots to rootRows(discoveredRoots, repository, expanded, servers, searching, allFilesAccess)
                        }
                    }
                    roots = newRoots
                    homeRows
                }
                is Location.Local -> withContext(Dispatchers.IO) { dirRows(target.path) }
                is Location.Dlna -> dlnaRows(target)
                is Location.Smb -> withContext(Dispatchers.IO) { smbRows(target) }
            }
            // Пользователь мог уйти в другую папку, пока читали эту
            if (location != target) return@launch
            val nextRows = newRows ?: emptyList()
            val nextHome = target == Location.Home
            val previousRows = rows
            // Home refreshes (DLNA discovery, history, saved sources) normally change only a few rows.
            // Do not rebind the whole visible grid. Cross-mode navigation still replaces view types.
            val diff = if (displayedHome && nextHome && previousRows.isNotEmpty()) {
                withContext(Dispatchers.Default) { calculateHomeDiff(previousRows, nextRows) }
            } else null
            if (location != target) return@launch
            progress.isVisible = false
            startupTrace("home.applyRows") {
                rows = nextRows
                displayedHome = nextHome
                if (diff != null) diff.dispatchUpdatesTo(adapter) else adapter.notifyDataSetChanged()
            }
            val hasContent = rows.any { it.type != RowType.PARENT }
            emptyView.isVisible = !hasContent
            emptyView.setText(if (newRows == null) R.string.files_no_access else R.string.files_empty)
            focusRow(rows.indexOfFirst { it.path == focusPath && it.type != RowType.HEADER }.takeIf { it >= 0 }
                ?: rows.indexOfFirst { it.type != RowType.PARENT && it.type != RowType.HEADER }.takeIf { it >= 0 } ?: 0)
            if (nextHome) {
                list.doOnPreDraw {
                    if (rows === nextRows && location == target) {
                        val now = SystemClock.elapsedRealtime()
                        Log.i("LunaStartup", "home.rowsReady: totalMs=${now - requestedAt} sinceCreateMs=${now - activityCreatedAt} count=${nextRows.size} reusedGrid=${diff != null}")
                    }
                }
            }
        }
    }

    /** Главный экран: передаём готовые данные, не связывая построение строк с Activity. */
    private fun rootRows(
        storageRoots: List<StorageRoot>, repo: SettingsRepository, expanded: Boolean,
        servers: List<DlnaServer>, searching: Boolean, allFilesAccess: Boolean
    ): List<Row> = HomeRowsLogic.build(
        context = this,
        history = repo.getWatchHistory(),
        historyExpanded = expanded,
        playlists = repo.getSavedPlaylists(),
        hasAllFilesAccess = allFilesAccess,
        roots = storageRoots,
        smbServers = repo.getSmbServers(),
        dlnaServers = servers,
        dlnaSearching = searching
    )

    private fun searchDlna() {
        if (dlnaSearching) return
        dlnaSearching = true
        if (location == Location.Home) open(Location.Home, focusPath = focusedPath())
        lifecycleScope.launch {
            dlnaServers = dlnaClient.discover()
            dlnaSearching = false
            if (location == Location.Home) open(Location.Home, focusPath = focusedPath())
        }
    }

    /** Содержимое папки или null, если ее не прочитать. */
    private fun dirRows(path: String): List<Row>? {
        val files = File(path).listFiles() ?: return null
        val entries = FileBrowserLogic.visibleEntries(
            files.map { FileEntry(it.name, it.absolutePath, it.isDirectory, if (it.isDirectory) 0L else it.length()) }
        )
        val parent = parentOf(path)
        val parentTitle = (parent as? Location.Local)?.path ?: getString(R.string.app_name)
        val result = mutableListOf(Row(RowType.PARENT, "..", parentTitle, (parent as? Location.Local)?.path.orEmpty()))
        entries.forEach { entry ->
            result.add(
                when {
                    entry.isDirectory -> Row(RowType.DIR, entry.name, getString(R.string.files_folder), entry.path)
                    entry.isPlaylist -> Row(RowType.PLAYLIST, entry.name, FileBrowserLogic.formatSize(entry.size, sizeUnits), entry.path)
                    else -> Row(RowType.VIDEO, entry.name, FileBrowserLogic.formatSize(entry.size, sizeUnits), entry.path)
                }
            )
        }
        return result
    }

    /** Содержимое папки медиасервера: сначала папки, потом видео, по имени с учетом чисел. */
    private suspend fun dlnaRows(target: Location.Dlna): List<Row>? {
        val entries = dlnaClient.browse(target.server, target.objectId) ?: return null
        val parentTitle = target.parent?.title ?: getString(R.string.app_name)
        val result = mutableListOf(Row(RowType.PARENT, "..", parentTitle, ""))
        val sorted = entries.sortedWith(compareBy<DlnaEntry> { !it.isContainer }.then { a, b ->
            FileBrowserLogic.naturalCompare(a.title, b.title)
        })
        sorted.forEach { entry ->
            if (entry.isContainer) {
                val child = Location.Dlna(target.server, entry.id, entry.title, target)
                result.add(Row(RowType.DLNA_FOLDER, entry.title, getString(R.string.files_folder), dlnaKey(child), entry))
            } else {
                val size = if (entry.size > 0) FileBrowserLogic.formatSize(entry.size, sizeUnits) else ""
                result.add(Row(RowType.DLNA_VIDEO, entry.title, size, entry.url.orEmpty(), entry))
            }
        }
        return result
    }

    /** Содержимое сетевой папки SMB или null, если не удалось подключиться или прочитать ее. */
    private fun smbRows(target: Location.Smb): List<Row>? {
        val entries = try {
            SmbConnections.list(target.address, target.server)
        } catch (e: Exception) {
            val message = e.message ?: e.javaClass.simpleName
            runOnUiThread { Toast.makeText(this, getString(R.string.home_smb_error, message), Toast.LENGTH_LONG).show() }
            return null
        }
        smbFileNames = entries.filter { !it.isDirectory }.map { it.name }
        val parent = smbParent(target)
        val parentTitle = (parent as? Location.Smb)?.let { SmbLogic.format(it.address) } ?: getString(R.string.app_name)
        val result = mutableListOf(Row(RowType.PARENT, "..", parentTitle, ""))
        FileBrowserLogic.visibleEntries(entries.map { FileEntry(it.name, it.name, it.isDirectory, it.size) }).forEach { entry ->
            val address = target.address.copy(path = SmbLogic.childPath(target.address.path, entry.name))
            val key = SmbConnections.uriOf(address).toString()
            when {
                entry.isDirectory -> result.add(Row(RowType.SMB_DIR, entry.name, getString(R.string.files_folder), key, address))
                entry.isVideo -> result.add(Row(RowType.SMB_VIDEO, entry.name, FileBrowserLogic.formatSize(entry.size, sizeUnits), key, address))
            }
        }
        return result
    }

    // Фокус на строку после загрузки списка (для пульта): сначала прокрутка, затем фокус после разметки
    private fun focusRow(index: Int) {
        if (index !in rows.indices) return
        // Прокручиваем к разделу и возвращаем фокус по фактической раскладке.
        val expectedRows = rows
        val expectedLocation = location
        val firstInSection = if (index > 0 && rows[index - 1].type == RowType.HEADER) index - 1 else index
        list.doOnNextLayout {
            if (rows === expectedRows && location == expectedLocation) {
                list.findViewHolderForAdapterPosition(index)?.itemView?.requestFocus()
                    ?: list.findViewHolderForAdapterPosition(firstInSection)?.itemView?.takeIf { it.isFocusable }?.requestFocus()
            }
        }
        list.scrollToPosition(firstInSection)
    }

    private fun onRowClick(row: Row) {
        when (row.type) {
            RowType.HEADER -> Unit
            RowType.HISTORY -> resume(row.data as HistoryEntry)
            RowType.HISTORY_TOGGLE -> {
                historyExpanded = !historyExpanded
                open(Location.Home, focusPath = row.path)
            }
            RowType.SAVED_PLAYLIST -> (row.data as SavedPlaylist).let {
                playUrl(it.url, HistorySource(HistoryEntry.KIND_PLAYLIST, it.url, it.name))
            }
            RowType.ADD_PLAYLIST -> showPlaylistDialog(null)
            RowType.ACCESS -> requestAllFilesAccess()
            RowType.STORAGE, RowType.DIR -> open(Location.Local(row.path))
            RowType.DLNA_SERVER -> (row.data as DlnaServer).let {
                open(Location.Dlna(it, DlnaLogic.ROOT_ID, it.name, null))
            }
            RowType.DLNA_SEARCH -> searchDlna()
            RowType.SMB_SERVER -> (row.data as SmbServer).let { server ->
                SmbLogic.parseAddress(server.address)?.let { open(Location.Smb(server, it)) }
            }
            RowType.ADD_SMB -> showSmbDialog(null)
            RowType.SMB_DIR -> (location as? Location.Smb)?.let { open(it.copy(address = row.data as SmbAddress)) }
            RowType.SMB_VIDEO -> playSmbFolder(row)
            RowType.PARENT -> when (val current = location) {
                is Location.Local -> open(parentOf(current.path), focusPath = current.path)
                is Location.Dlna -> open(current.parent ?: Location.Home, focusPath = dlnaKey(current))
                is Location.Smb -> open(smbParent(current), focusPath = smbKey(current))
                Location.Home -> Unit
            }
            RowType.DLNA_FOLDER -> (location as? Location.Dlna)?.let { current ->
                val entry = row.data as DlnaEntry
                open(Location.Dlna(current.server, entry.id, entry.title, current))
            }
            RowType.VIDEO -> playFolder(row)
            RowType.DLNA_VIDEO -> playDlnaFolder(row)
            RowType.PLAYLIST -> {
                val uri = Uri.fromFile(File(row.path))
                play(listOf(uri), listOf(row.title), 0, HistorySource(HistoryEntry.KIND_PLAYLIST, uri.toString(), row.title))
            }
        }
    }

    // Долгое нажатие: изменить плейлист или убрать запись из истории
    private fun onRowLongClick(row: Row): Boolean {
        when (row.type) {
            RowType.SAVED_PLAYLIST -> showPlaylistDialog(row.data as SavedPlaylist)
            RowType.SMB_SERVER -> showSmbDialog(row.data as SmbServer)
            RowType.HISTORY -> {
                val entry = row.data as HistoryEntry
                ChoiceDialog.show(this, entry.title, listOf(getString(R.string.home_history_remove)), -1) {
                    repository.removeWatchHistory(entry.key)
                    open(Location.Home)
                }
            }
            else -> return false
        }
        return true
    }

    // ==================== ВОСПРОИЗВЕДЕНИЕ ====================

    // Видео папки открываются плейлистом с выбранного: следующая серия запускается сама
    private fun playFolder(selected: Row) {
        val dir = (location as? Location.Local)?.path ?: return
        val videos = rows.filter { it.type == RowType.VIDEO }
        play(
            videos.map { Uri.fromFile(File(it.path)) },
            videos.map { it.title },
            videos.indexOf(selected).coerceAtLeast(0),
            HistorySource(HistoryEntry.KIND_FOLDER, dir, File(dir).name)
        )
    }

    private fun playDlnaFolder(selected: Row) {
        val current = location as? Location.Dlna ?: return
        val videos = rows.filter { it.type == RowType.DLNA_VIDEO }.map { it.data as DlnaEntry }
        playDlna(videos, videos.indexOf(selected.data as DlnaEntry).coerceAtLeast(0), current.server, current.objectId, current.title)
    }

    private fun playDlna(videos: List<DlnaEntry>, startIndex: Int, server: DlnaServer, objectId: String, title: String) {
        val source = HistorySource(HistoryEntry.KIND_DLNA, HomeLogic.dlnaSource(server.location, objectId), title)
        val intent = playerIntent(videos.map { Uri.parse(it.url) }, videos.map { it.title }, startIndex, source, titlesAreNames = true)
        // Субтитры, которые отдает сервер (например, .srt рядом с видео у MiniDLNA)
        if (videos.any { it.subtitleUrls.isNotEmpty() }) {
            intent.putParcelableArrayListExtra("video_list.subtitles", ArrayList(videos.map { video ->
                Bundle().apply {
                    putParcelableArray("uris", video.subtitleUrls.map { Uri.parse(it) }.toTypedArray())
                    putStringArray("names", video.subtitleUrls.map { Uri.parse(it).lastPathSegment.orEmpty() }.toTypedArray())
                }
            }))
        }
        startActivity(intent)
    }

    private fun playSmbFolder(selected: Row) {
        val current = location as? Location.Smb ?: return
        val videos = rows.filter { it.type == RowType.SMB_VIDEO }
        playSmb(videos.map { it.data as SmbAddress }, videos.indexOf(selected).coerceAtLeast(0), current.address, smbFileNames)
    }

    private fun playSmb(videos: List<SmbAddress>, startIndex: Int, folder: SmbAddress, fileNames: List<String>) {
        val folderName = folder.path.substringAfterLast('/').ifEmpty { folder.share }
        val source = HistorySource(HistoryEntry.KIND_SMB, SmbConnections.uriOf(folder).toString(), folderName)
        val names = videos.map { it.path.substringAfterLast('/') }
        val intent = playerIntent(videos.map { SmbConnections.uriOf(it) }, names, startIndex, source)
        // Субтитры рядом с видео в той же сетевой папке
        val subtitles = names.map { SmbLogic.subtitlesFor(it, fileNames) }
        if (subtitles.any { it.isNotEmpty() }) {
            intent.putParcelableArrayListExtra("video_list.subtitles", ArrayList(subtitles.map { list ->
                Bundle().apply {
                    putParcelableArray("uris", list.map { SmbConnections.uriOf(folder.copy(path = SmbLogic.childPath(folder.path, it))) }.toTypedArray())
                    putStringArray("names", list.toTypedArray())
                }
            }))
        }
        startActivity(intent)
    }

    // SMB: заново читаем сетевую папку и открываем ее видео с последнего просмотренного
    private fun resumeSmb(entry: HistoryEntry) {
        val folder = SmbConnections.addressOf(Uri.parse(entry.source)) ?: return
        progress.isVisible = true
        lifecycleScope.launch {
            val entries = withContext(Dispatchers.IO) {
                try {
                    SmbConnections.list(folder)
                } catch (e: Exception) {
                    null
                }
            }
            progress.isVisible = false
            val videos = entries?.let { list ->
                FileBrowserLogic.visibleEntries(list.map { FileEntry(it.name, it.name, it.isDirectory, it.size) }).filter { it.isVideo }
            }.orEmpty().map { folder.copy(path = SmbLogic.childPath(folder.path, it.name)) }
            val index = videos.indexOfFirst { SmbConnections.uriOf(it).toString() == entry.uri }
            if (entries == null || index < 0) {
                Toast.makeText(this@FileBrowserActivity, R.string.home_unavailable, Toast.LENGTH_LONG).show()
                return@launch
            }
            playSmb(videos, index, folder, entries.filter { !it.isDirectory }.map { it.name })
        }
    }

    /** Продолжить просмотр: папка снова открывается плейлистом с последнего видео, плейлист - по ссылке. */
    private fun resume(entry: HistoryEntry) {
        val source = HistorySource(entry.kind, entry.source, entry.sourceName)
        when (entry.kind) {
            HistoryEntry.KIND_FOLDER -> {
                val files = File(entry.source).listFiles()
                val videos = files?.let { list ->
                    FileBrowserLogic.visibleEntries(list.map { FileEntry(it.name, it.absolutePath, it.isDirectory) }).filter { it.isVideo }
                }.orEmpty()
                val uris = videos.map { Uri.fromFile(File(it.path)) }
                val index = uris.indexOfFirst { it.toString() == entry.uri }
                if (index < 0) {
                    Toast.makeText(this, R.string.home_unavailable, Toast.LENGTH_LONG).show()
                    return
                }
                play(uris, videos.map { it.name }, index, source)
            }
            HistoryEntry.KIND_DLNA -> resumeDlna(entry)
            HistoryEntry.KIND_SMB -> resumeSmb(entry)
            else -> playUrl(entry.source, source)
        }
    }

    // DLNA: заново читаем папку сервера (адрес сервера в сети мог смениться) и ищем видео по ссылке или имени
    private fun resumeDlna(entry: HistoryEntry) {
        val (serverLocation, objectId) = HomeLogic.parseDlnaSource(entry.source) ?: return
        progress.isVisible = true
        lifecycleScope.launch {
            val server = dlnaClient.describe(serverLocation)
            val videos = server?.let { dlnaClient.browse(it, objectId) }?.filter { !it.isContainer }
                ?.sortedWith { a, b -> FileBrowserLogic.naturalCompare(a.title, b.title) }
            progress.isVisible = false
            val index = videos?.indexOfFirst { it.url == entry.uri }?.takeIf { it >= 0 }
                ?: videos?.indexOfFirst { it.title == entry.title }?.takeIf { it >= 0 }
            if (server == null || videos == null || index == null) {
                Toast.makeText(this@FileBrowserActivity, R.string.home_unavailable, Toast.LENGTH_LONG).show()
                return@launch
            }
            playDlna(videos, index, server, objectId, entry.sourceName)
        }
    }

    // Плейлист по ссылке: содержимое проверяется как M3U даже без расширения (get.php?...)
    private fun playUrl(url: String, source: HistorySource) {
        val intent = playerIntent(listOf(Uri.parse(url)), listOf(source.name), 0, source, titlesAreNames = true)
            .putExtra(IntentUtils.EXTRA_FORCE_M3U, true)
        startActivity(intent)
    }

    private fun play(uris: List<Uri>, fileNames: List<String>, startIndex: Int, source: HistorySource) {
        startActivity(playerIntent(uris, fileNames, startIndex, source))
    }

    /**
     * @param titlesAreNames названия уже без расширения (DLNA, плейлист), иначе это имена файлов
     */
    private fun playerIntent(
        uris: List<Uri>,
        names: List<String>,
        startIndex: Int,
        source: HistorySource,
        titlesAreNames: Boolean = false
    ): Intent =
        // Ссылки передаем в extras, а не в data: file:// в data система запрещает (FileUriExposedException)
        Intent(this, PlayerActivity::class.java).apply {
            putParcelableArrayListExtra("video_list", ArrayList(uris))
            putExtra("video_list.name", names.map { if (titlesAreNames) it else it.substringBeforeLast('.') }.toTypedArray())
            if (!titlesAreNames) putExtra("video_list.filename", names.toTypedArray())
            putExtra("start_index", startIndex)
            putExtra(IntentUtils.EXTRA_HISTORY_KIND, source.kind)
            putExtra(IntentUtils.EXTRA_HISTORY_SOURCE, source.source)
            putExtra(IntentUtils.EXTRA_HISTORY_NAME, source.name)
            // Если плеер уже открыт под этим экраном, возвращаемся в него, а не открываем второй
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

    // ==================== ПЛЕЙЛИСТЫ ПО ССЫЛКЕ ====================

    // Добавление (playlist = null) или изменение плейлиста по ссылке
    private fun showPlaylistDialog(playlist: SavedPlaylist?) {
        val dialog = Dialog(this, R.style.Theme_App_Dialog)
        dialog.setContentView(R.layout.dialog_saved_playlist)
        // Поля прокручиваются над клавиатурой, а не уходят под нее
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val title = dialog.findViewById<TextView>(R.id.dialog_title)
        val editName = dialog.findViewById<EditText>(R.id.edit_name)
        val editUrl = dialog.findViewById<EditText>(R.id.edit_url)
        val btnDelete = dialog.findViewById<Button>(R.id.btn_delete)

        title.setText(if (playlist == null) R.string.home_playlist_add else R.string.home_playlist_edit)
        editName.setText(playlist?.name.orEmpty())
        editUrl.setText(playlist?.url.orEmpty())
        btnDelete.isVisible = playlist != null

        btnDelete.setOnClickListener {
            playlist?.let { repository.removeSavedPlaylist(it.id) }
            dialog.dismiss()
            open(Location.Home)
        }
        dialog.findViewById<Button>(R.id.btn_cancel).setOnClickListener { dialog.dismiss() }
        dialog.findViewById<Button>(R.id.btn_save).setOnClickListener {
            val url = editUrl.text.toString().trim()
            if (url.isEmpty()) {
                Toast.makeText(this, R.string.home_playlist_url_empty, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val name = editName.text.toString().trim().ifEmpty { HomeLogic.defaultPlaylistName(url) }
            val id = playlist?.id ?: UUID.randomUUID().toString()
            repository.putSavedPlaylist(SavedPlaylist(id, name, url))
            dialog.dismiss()
            open(Location.Home, focusPath = "playlist:$id")
        }
        dialog.show()
        (if (playlist == null) editUrl else editName).requestFocus()
    }

    // ==================== СЕТЕВЫЕ ПАПКИ SMB ====================

    // Добавление (server = null) или изменение сетевой папки
    private fun showSmbDialog(server: SmbServer?) {
        val dialog = Dialog(this, R.style.Theme_App_Dialog)
        dialog.setContentView(R.layout.dialog_smb_server)
        // Поля прокручиваются над клавиатурой, а не уходят под нее
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val title = dialog.findViewById<TextView>(R.id.dialog_title)
        val editName = dialog.findViewById<EditText>(R.id.edit_name)
        val editAddress = dialog.findViewById<EditText>(R.id.edit_address)
        val editUser = dialog.findViewById<EditText>(R.id.edit_user)
        val editPassword = dialog.findViewById<EditText>(R.id.edit_password)
        val btnDelete = dialog.findViewById<Button>(R.id.btn_delete)

        title.setText(if (server == null) R.string.home_smb_add else R.string.home_smb_title)
        editName.setText(server?.name.orEmpty())
        editAddress.setText(server?.address.orEmpty())
        editUser.setText(server?.user.orEmpty())
        editPassword.setText(server?.password.orEmpty())
        btnDelete.isVisible = server != null

        btnDelete.setOnClickListener {
            server?.let { repository.removeSmbServer(it.id) }
            dialog.dismiss()
            open(Location.Home)
        }
        dialog.findViewById<Button>(R.id.btn_cancel).setOnClickListener { dialog.dismiss() }
        dialog.findViewById<Button>(R.id.btn_save).setOnClickListener {
            val address = SmbLogic.parseAddress(editAddress.text.toString())
            if (address == null) {
                Toast.makeText(this, R.string.home_smb_address_invalid, Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val formatted = SmbLogic.format(address)
            val name = editName.text.toString().trim().ifEmpty { formatted.removePrefix("smb://") }
            val id = server?.id ?: UUID.randomUUID().toString()
            // Имя пользователя вида DOMAIN\user - домен отдельно
            val userInput = editUser.text.toString().trim()
            val domain = if (userInput.contains('\\')) userInput.substringBefore('\\') else ""
            val user = userInput.substringAfter('\\')
            repository.putSmbServer(SmbServer(id, name, formatted, user, editPassword.text.toString(), domain))
            dialog.dismiss()
            open(Location.Home, focusPath = "smb_server:$id")
        }
        dialog.show()
        (if (server == null) editAddress else editName).requestFocus()
    }

    // ==================== СПИСОК ====================

    private inner class FileAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val icon: ImageView = view.findViewById(R.id.file_icon)
            val title: TextView = view.findViewById(R.id.file_title)
            val details: TextView = view.findViewById(R.id.file_details)
            val watchProgress: ProgressBar = view.findViewById(R.id.file_watch_progress)
        }

        inner class HeaderHolder(view: View) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(R.id.header_title)
        }

        override fun getItemViewType(position: Int): Int = when {
            rows[position].type == RowType.HEADER -> 1
            displayedHome && rows[position].type == RowType.HISTORY -> 2
            displayedHome -> 3
            else -> 0
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return when (viewType) {
                1 -> HeaderHolder(inflater.inflate(R.layout.item_file_header, parent, false))
                2 -> Holder(inflater.inflate(R.layout.item_luna_home_history, parent, false))
                3 -> Holder(inflater.inflate(R.layout.item_luna_home_source, parent, false))
                else -> Holder(inflater.inflate(R.layout.item_file_entry, parent, false))
            }
        }

        override fun getItemCount(): Int = rows.size

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val row = rows[position]
            if (holder is HeaderHolder) {
                holder.title.text = row.title
                return
            }
            holder as Holder
            holder.title.text = row.title
            holder.details.text = row.details
            holder.details.isVisible = row.details.isNotEmpty()
            val entry = if (row.type == RowType.HISTORY) row.data as? HistoryEntry else null
            val progress = entry?.let { HomeLogic.watchProgress(it.positionMs, it.durationMs) }
            // При повторном использовании строки сбрасываем прогресс для файлов и источников.
            holder.watchProgress.progress = progress ?: 0
            holder.watchProgress.isVisible = progress != null
            holder.icon.setImageResource(
                when (row.type) {
                    RowType.HEADER, RowType.HISTORY -> R.drawable.ic_luna_playback
                    RowType.HISTORY_TOGGLE, RowType.SAVED_PLAYLIST, RowType.PLAYLIST -> R.drawable.ic_luna_library_playlist
                    RowType.ADD_PLAYLIST -> R.drawable.ic_luna_library_add
                    RowType.ACCESS -> R.drawable.ic_luna_library_access
                    RowType.STORAGE -> R.drawable.ic_luna_library_storage
                    RowType.DLNA_SERVER -> R.drawable.ic_luna_library_server
                    RowType.SMB_SERVER -> R.drawable.ic_luna_library_shared
                    RowType.ADD_SMB -> R.drawable.ic_luna_library_add
                    RowType.DLNA_SEARCH -> R.drawable.ic_luna_library_refresh
                    RowType.PARENT -> R.drawable.ic_luna_previous
                    RowType.DIR, RowType.DLNA_FOLDER, RowType.SMB_DIR -> R.drawable.ic_luna_library_folder
                    RowType.VIDEO, RowType.DLNA_VIDEO, RowType.SMB_VIDEO -> R.drawable.ic_luna_video
                }
            )
            holder.itemView.setOnClickListener { onRowClick(row) }
            holder.itemView.setOnLongClickListener { onRowLongClick(row) }
        }
    }
}

internal fun calculateHomeDiff(previous: List<Row>, next: List<Row>): DiffUtil.DiffResult =
    DiffUtil.calculateDiff(object : DiffUtil.Callback() {
        override fun getOldListSize() = previous.size
        override fun getNewListSize() = next.size
        override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            val old = previous[oldItemPosition]
            val new = next[newItemPosition]
            return old.type == new.type && if (old.type == RowType.HEADER) old.title == new.title else old.path == new.path
        }
        override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
            previous[oldItemPosition] == next[newItemPosition]
    })

/** Resolve the grid before laying out any cards, using RecyclerView's current layout
 *  width (which is also available during auto-measure), not its previously laid out width.
 *  Fast initial data and subsequent size changes follow the same path. */
internal class HomeGridLayoutManager(
    context: Context,
    private val isHome: () -> Boolean
) : GridLayoutManager(context, 1) {
    private val resources = context.resources

    override fun onLayoutChildren(recycler: RecyclerView.Recycler, state: RecyclerView.State) {
        val contentWidth = width - paddingLeft - paddingRight
        if (!state.isPreLayout && contentWidth > 0) {
            val widthDp = (contentWidth / resources.displayMetrics.density).toInt()
            val columns = HomeLogic.homeColumns(widthDp, isHome(), resources.configuration.fontScale)
            if (spanCount != columns) {
                spanCount = columns
                Log.i("LunaStartup", "home.gridColumns: widthDp=${widthDp} columns=${columns} home=${isHome()}")
            }
        }
        super.onLayoutChildren(recycler, state)
    }
}
