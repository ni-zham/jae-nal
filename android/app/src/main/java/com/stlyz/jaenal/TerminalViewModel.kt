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
 * Owns the PTY session lifetime and turns Rust screen snapshots into Compose
 * state. Everything that touches the native side is funnelled through a single
 * dispatcher so keystrokes, resizes and mouse events stay ordered.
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

    val nativeAvailable: Boolean = NativeTerminal.AVAILABLE

    private var sessionId: Long = 0L
    private var pollJob: Job? = null
    private var lastCols = 0
    private var lastRows = 0
    private var lastBellCount = 0
    private var lastTitleVersion = -1
    private var lastClipboardVersion = -1
    private var selectionAnchor: Pair<Int, Int>? = null

    /** Serialises native calls so keystrokes keep their order. */
    private val ptyDispatcher = Dispatchers.IO.limitedParallelism(1)

    // ---- session lifecycle ------------------------------------------------

    fun onGridSize(cols: Int, rows: Int) {
        if (cols <= 0 || rows <= 0) return
        if (sessionId == 0L) {
            start(cols, rows)
            return
        }
        if (cols == lastCols && rows == lastRows) return
        lastCols = cols
        lastRows = rows
        val id = sessionId
        viewModelScope.launch(ptyDispatcher) {
            NativeTerminal.nativeResize(id, cols, rows)
        }
    }

    fun restart() {
        val cols = if (lastCols > 0) lastCols else 80
        val rows = if (lastRows > 0) lastRows else 24
        stopSession()
        _snapshot.value = null
        _selection.value = null
        selectionAnchor = null
        _exited.value = false
        start(cols, rows)
    }

    private fun start(cols: Int, rows: Int) {
        if (!nativeAvailable) {
            _exited.value = true
            return
        }
        val home = getApplication<Application>().filesDir.absolutePath
        val id = NativeTerminal.nativeStart(cols, rows, SHELL, home)
        if (id == 0L) {
            _exited.value = true
            return
        }
        sessionId = id
        lastCols = cols
        lastRows = rows
        lastBellCount = 0
        lastTitleVersion = -1
        lastClipboardVersion = -1
        _title.value = ""
        _clipboard.value = ""
        _exited.value = false

        pollJob?.cancel()
        pollJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                val current = sessionId
                if (current == 0L) break
                val polled = NativeTerminal.nativePoll(current)
                if (polled == -2) break
                if (polled > 0) {
                    val raw = NativeTerminal.nativeSnapshot(current)
                    val parsed = raw?.let { TerminalSnapshot.parse(it) }
                    if (parsed != null) {
                        _snapshot.value = parsed
                        // The title string only crosses JNI when it actually
                        // changed, so the 60 Hz poll stays allocation free.
                        if (parsed.titleVersion != lastTitleVersion) {
                            lastTitleVersion = parsed.titleVersion
                            _title.value = NativeTerminal.nativeTitle(current) ?: ""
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
                    break
                }
                delay(FRAME_MS)
            }
        }
    }

    private fun stopSession() {
        pollJob?.cancel()
        pollJob = null
        val id = sessionId
        sessionId = 0L
        if (id != 0L) {
            runCatching { NativeTerminal.nativeStop(id) }
        }
    }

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

    override fun onCleared() {
        stopSession()
        super.onCleared()
    }

    companion object {
        /** Always present on Android, no root required, no bundled userland. */
        const val SHELL = "/system/bin/sh"
        private const val FRAME_MS = 16L
    }
}
