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
 * Owns the PTY session lifetime and the polling loop that turns Rust screen
 * snapshots into Compose state.
 */
class TerminalViewModel(application: Application) : AndroidViewModel(application) {

    private val _snapshot = MutableStateFlow<TerminalSnapshot?>(null)
    val snapshot: StateFlow<TerminalSnapshot?> = _snapshot.asStateFlow()

    private val _exited = MutableStateFlow(false)
    val exited: StateFlow<Boolean> = _exited.asStateFlow()

    private var sessionId: Long = 0L
    private var pollJob: Job? = null
    private var lastCols = 0
    private var lastRows = 0

    /** Serialises PTY writes so keystrokes keep their order. */
    private val ptyDispatcher = Dispatchers.IO.limitedParallelism(1)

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

    fun send(text: String) {
        if (text.isEmpty()) return
        val id = sessionId
        if (id == 0L) return
        val bytes = text.toByteArray(Charsets.UTF_8)
        viewModelScope.launch(ptyDispatcher) {
            NativeTerminal.nativeWrite(id, bytes)
        }
    }

    /** Positive `delta` scrolls back into history. */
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

    fun restart() {
        val cols = if (lastCols > 0) lastCols else 80
        val rows = if (lastRows > 0) lastRows else 24
        stopSession()
        _snapshot.value = null
        _exited.value = false
        start(cols, rows)
    }

    private fun start(cols: Int, rows: Int) {
        val home = getApplication<Application>().filesDir.absolutePath
        val id = NativeTerminal.nativeStart(cols, rows, SHELL, home)
        if (id == 0L) {
            _exited.value = true
            return
        }
        sessionId = id
        lastCols = cols
        lastRows = rows
        _exited.value = false

        pollJob?.cancel()
        pollJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                val current = sessionId
                if (current == 0L) break
                when (val changed = NativeTerminal.nativePoll(current)) {
                    -2 -> break
                    in 1..Int.MAX_VALUE -> {
                        val raw = NativeTerminal.nativeSnapshot(current)
                        if (raw != null) {
                            TerminalSnapshot.parse(raw)?.let { _snapshot.value = it }
                        }
                    }
                    else -> Unit
                }
                if (!NativeTerminal.nativeIsAlive(current)) {
                    _exited.value = true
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
