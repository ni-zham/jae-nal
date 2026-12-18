package com.stlyz.jaenal

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Turns Rust screen snapshots into Compose state.
 *
 * The sessions themselves live in [SessionRegistry], not here, so they outlive
 * this ViewModel: rotating the device, or leaving the app while [SessionService]
 * holds the process up, keeps every shell and its scrollback.
 *
 * Only the visible session is polled: a hidden tab costs no frames, and because
 * the reader thread in the core feeds the screen model whether or not anybody
 * looks, switching back shows the full history instead of a gap.
 */
class TerminalViewModel(application: Application) : AndroidViewModel(application) {

    private val _snapshot = MutableStateFlow<TerminalSnapshot?>(null)
    val snapshot: StateFlow<TerminalSnapshot?> = _snapshot.asStateFlow()

    private val _exited = MutableStateFlow(false)
    val exited: StateFlow<Boolean> = _exited.asStateFlow()

    private val _selection = MutableStateFlow<TerminalSelection?>(null)
    val selection: StateFlow<TerminalSelection?> = _selection.asStateFlow()

    private val _bell = MutableStateFlow(0)
    val bell: StateFlow<Int> = _bell.asStateFlow()

    /** Title the child set with OSC 0 / OSC 2, empty when it never did. */
    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    /** Text the child pushed with OSC 52; the activity copies it out. */
    private val _clipboard = MutableStateFlow("")
    val clipboard: StateFlow<String> = _clipboard.asStateFlow()

    val tabs: StateFlow<List<TerminalTab>> = SessionRegistry.tabs
    val activeTab: StateFlow<Int> = SessionRegistry.active

    val nativeAvailable: Boolean = NativeTerminal.AVAILABLE

    // Written on the main thread, read by the poll loop, hence @Volatile.
    @Volatile
    private var sessionId: Long = 0L
    private var pollJob: Job? = null
    private var lastCols = 0
    private var lastRows = 0
    private var lastBellCount = 0
    private var lastTitleVersion = -1
    private var lastClipboardVersion = -1
    @Volatile
    private var needFreshFrame = false
    private var selectionAnchor: Pair<Int, Int>? = null

    /** Serialises native calls so keystrokes keep their order. */
    private val ptyDispatcher = Dispatchers.IO.limitedParallelism(1)

    init {
        // Coming back to a process the service kept alive: adopt whatever is
        // already running instead of opening a second shell on top of it.
        val existing = SessionRegistry.tabs.value
        if (existing.isNotEmpty() && nativeAvailable) {
            val index = SessionRegistry.active.value.coerceIn(0, existing.lastIndex)
            activate(existing[index].id, index)
        }
    }

    // ---- tabs and session lifecycle ---------------------------------------

    fun onGridSize(cols: Int, rows: Int) {
        if (cols <= 0 || rows <= 0) return
        if (SessionRegistry.count == 0) {
            openTab(cols, rows)
            return
        }
        if (cols == lastCols && rows == lastRows) return
        lastCols = cols
        lastRows = rows
        // Every tab follows the grid, including the hidden ones, so a session
        // that comes back later is already the right size.
        viewModelScope.launch(ptyDispatcher) {
            SessionRegistry.resizeAll(cols, rows)
        }
    }

    /** Opens a new session in a new tab and switches to it. */
    fun newTab() {
        openTab(
            if (lastCols > 0) lastCols else DEFAULT_COLS,
            if (lastRows > 0) lastRows else DEFAULT_ROWS,
        )
    }

    fun selectTab(index: Int) {
        val tab = SessionRegistry.tabs.value.getOrNull(index) ?: return
        if (index == SessionRegistry.active.value) return
        activate(tab.id, index)
    }

    fun closeTab(index: Int) {
        if (SessionRegistry.tabs.value.getOrNull(index) == null) return
        // Captured before the close: the registry clamps its own active index,
        // so reading it afterwards would lose the pre-close value.
        val activeBefore = SessionRegistry.active.value
        val wasActive = index == activeBefore
        if (wasActive) stopPolling()
        val remaining = SessionRegistry.close(index)
        syncService()

        if (remaining.isEmpty()) {
            // Never leave the app without a shell: closing the last tab opens a
            // fresh one instead of an empty screen.
            sessionId = 0L
            _snapshot.value = null
            _selection.value = null
            selectionAnchor = null
            _title.value = ""
            _exited.value = false
            openTab(
            if (lastCols > 0) lastCols else DEFAULT_COLS,
            if (lastRows > 0) lastRows else DEFAULT_ROWS,
        )
            return
        }

        val nextIndex = TabLayout.activeAfterClose(activeBefore, index, remaining.size)
        if (wasActive) {
            activate(remaining[nextIndex].id, nextIndex)
        } else {
            SessionRegistry.setActive(nextIndex)
        }
    }

    /** Replaces the shell of the active tab, keeping its tab and size. */
    fun restart() {
        val index = SessionRegistry.active.value
        if (SessionRegistry.tabs.value.getOrNull(index) == null) return
        val cols = if (lastCols > 0) lastCols else DEFAULT_COLS
        val rows = if (lastRows > 0) lastRows else DEFAULT_ROWS
        stopPolling()
        sessionId = 0L
        if (!nativeAvailable) {
            _exited.value = true
            return
        }
        val tab = SessionRegistry.restart(index, cols, rows, SHELL, homeDir())
        if (tab == null) {
            _exited.value = true
            return
        }
        syncService()
        activate(tab.id, index)
    }

    private fun openTab(cols: Int, rows: Int) {
        if (!nativeAvailable) {
            _exited.value = true
            return
        }
        val tab = SessionRegistry.open(cols, rows, SHELL, homeDir())
        if (tab == null) {
            _exited.value = true
            return
        }
        lastCols = cols
        lastRows = rows
        syncService()
        activate(tab.id, SessionRegistry.tabs.value.lastIndex)
    }

    private fun activate(id: Long, index: Int) {
        stopPolling()
        sessionId = id
        SessionRegistry.setActive(index)
        _selection.value = null
        selectionAnchor = null
        _bell.value = 0
        _title.value = ""
        _clipboard.value = ""
        lastBellCount = 0
        lastTitleVersion = -1
        lastClipboardVersion = -1
        // Force one snapshot read: the grid may not have changed since the last
        // time this session was visible, and nativePoll would answer 0.
        needFreshFrame = true
        _snapshot.value = null
        _exited.value = SessionRegistry.tabs.value.getOrNull(index)?.exited ?: false
        if (lastCols > 0 && lastRows > 0) {
            viewModelScope.launch(ptyDispatcher) {
                NativeTerminal.nativeResize(id, lastCols, lastRows)
            }
        }
        startPolling()
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                val current = sessionId
                if (current == 0L) break
                val polled = NativeTerminal.nativePoll(current)
                if (polled == -2) break
                if (polled > 0 || needFreshFrame) {
                    needFreshFrame = false
                    val raw = NativeTerminal.nativeSnapshot(current)
                    val parsed = raw?.let { TerminalSnapshot.parse(it) }
                    if (parsed != null) {
                        _snapshot.value = parsed
                        // The title and clipboard strings only cross JNI when
                        // they actually changed, so the 60 Hz poll stays cheap.
                        if (parsed.titleVersion != lastTitleVersion) {
                            lastTitleVersion = parsed.titleVersion
                            val title = NativeTerminal.nativeTitle(current) ?: ""
                            _title.value = title
                            SessionRegistry.setTitle(current, title)
                        }
                        if (parsed.clipboardVersion != lastClipboardVersion) {
                            lastClipboardVersion = parsed.clipboardVersion
                            _clipboard.value = NativeTerminal.nativeClipboard(current) ?: ""
                        }
                    }
                }

                val bells = NativeTerminal.nativeBellCount(current)
                if (bells > lastBellCount) {
                    lastBellCount = bells
                    _bell.value = bells
                }

                if (!NativeTerminal.nativeIsAlive(current)) {
                    _exited.value = true
                    SessionRegistry.setExited(current, true)
                    break
                }
                delay(FRAME_MS)
            }
        }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun syncService() {
        runCatching { SessionService.sync(getApplication()) }
    }

    private fun homeDir(): String = getApplication<Application>().filesDir.absolutePath

    // ---- input ------------------------------------------------------------

    fun send(text: String) {
        if (text.isEmpty()) return
        clearSelection()
        val id = sessionId
        if (id == 0L) return
        val bytes = text.toByteArray(Charsets.UTF_8)
        viewModelScope.launch(ptyDispatcher) {
            NativeTerminal.nativeWrite(id, bytes)
        }
    }

    /** A tap becomes a mouse click for apps that asked for mouse reporting. */
    fun tap(col: Int, row: Int) {
        clearSelection()
        val id = sessionId
        if (id == 0L) return
        viewModelScope.launch(ptyDispatcher) {
            NativeTerminal.nativeMouse(id, 0, col, row)
            NativeTerminal.nativeMouse(id, 1, col, row)
        }
    }

    /** Drag with a button held, forwarded when the child asked for `?1002`. */
    fun drag(col: Int, row: Int) {
        val id = sessionId
        if (id == 0L) return
        viewModelScope.launch(ptyDispatcher) {
            NativeTerminal.nativeMouse(id, 4, col, row)
        }
    }

    /** Bare pointer motion for `?1003` apps. */
    fun hover(col: Int, row: Int) {
        val id = sessionId
        if (id == 0L) return
        viewModelScope.launch(ptyDispatcher) {
            NativeTerminal.nativeMouse(id, 5, col, row)
        }
    }

    // ---- scrolling --------------------------------------------------------

    fun scroll(delta: Int) {
        if (delta == 0) return
        val id = sessionId
        if (id == 0L) return
        viewModelScope.launch(ptyDispatcher) {
            NativeTerminal.nativeScroll(id, delta)
        }
    }

    fun scrollToBottom() {
        val id = sessionId
        if (id == 0L) return
        viewModelScope.launch(ptyDispatcher) {
            NativeTerminal.nativeScroll(id, 0)
        }
    }

    fun clearHistory() {
        val id = sessionId
        if (id == 0L) return
        viewModelScope.launch(ptyDispatcher) {
            NativeTerminal.nativeClearHistory(id)
        }
    }

    // ---- selection --------------------------------------------------------

    fun beginSelection(col: Int, row: Int) {
        selectionAnchor = col to row
        _selection.value = TerminalSelection.of(col, row, col, row)
    }

    fun extendSelection(col: Int, row: Int) {
        val anchor = selectionAnchor ?: return
        _selection.value = TerminalSelection.of(anchor.first, anchor.second, col, row)
    }

    fun selectWord(col: Int, row: Int) {
        val snap = _snapshot.value ?: return
        val range = snap.wordRangeAt(col, row)
        selectionAnchor = range.first to row
        _selection.value = TerminalSelection(range.first, row, range.last, row)
    }

    fun selectLine(row: Int) {
        val snap = _snapshot.value ?: return
        if (snap.cols <= 0) return
        selectionAnchor = 0 to row
        _selection.value = TerminalSelection(0, row, snap.cols - 1, row)
    }

    fun selectAll() {
        val snap = _snapshot.value ?: return
        if (snap.cols <= 0 || snap.rows <= 0) return
        selectionAnchor = 0 to 0
        _selection.value = TerminalSelection(0, 0, snap.cols - 1, snap.rows - 1)
    }

    fun clearSelection() {
        if (_selection.value == null && selectionAnchor == null) return
        selectionAnchor = null
        _selection.value = null
    }

    fun selectionText(): String {
        val snap = _snapshot.value ?: return ""
        val sel = _selection.value ?: return ""
        return snap.selectionText(sel)
    }

    fun screenText(): String = _snapshot.value?.allText() ?: ""

    /** Link under a cell, already filtered by [TerminalLinks]. */
    fun linkAt(col: Int, row: Int): String? {
        val snap = _snapshot.value ?: return null
        val raw = snap.linkUriAt(col, row) ?: return null
        return TerminalLinks.sanitize(raw)
    }

    override fun onCleared() {
        // Deliberately not stopping the sessions: the service is holding the
        // process, and the user may be coming right back.
        stopPolling()
        sessionId = 0L
        super.onCleared()
    }

    companion object {
        /** Always present on Android, no root required, no bundled userland. */
        const val SHELL = "/system/bin/sh"
        private const val FRAME_MS = 16L
        private const val DEFAULT_COLS = 80
        private const val DEFAULT_ROWS = 24
    }
}
