package com.stlyz.jaenal

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One PTY session: the native id plus the little the tab strip needs to draw it.
 *
 * Sessions live in the Rust core, not in a ViewModel, so a background tab keeps
 * parsing output and keeps its scrollback while the UI only polls the visible one.
 */
@Immutable
data class TerminalTab(
    val id: Long,
    val title: String = "",
    val exited: Boolean = false,
)

/**
 * Process-wide list of sessions.
 *
 * It lives outside the ViewModel on purpose: a ViewModel dies with the Activity,
 * and the whole point of [SessionService] is that the shells do not. Everything
 * here is called from the main thread except [resizeAll], which is guarded.
 *
 * Nothing is persisted, so a killed process still loses every shell; what this
 * buys is surviving a rotation, a config change or leaving the app.
 */
object SessionRegistry {

    private val _tabs = MutableStateFlow<List<TerminalTab>>(emptyList())
    val tabs: StateFlow<List<TerminalTab>> = _tabs.asStateFlow()

    private val _active = MutableStateFlow(0)
    val active: StateFlow<Int> = _active.asStateFlow()

    /** Serialises every mutation; a poll thread reads [tabs] concurrently. */
    private val lock = Any()

    val count: Int get() = _tabs.value.size

    fun activeId(): Long = _tabs.value.getOrNull(_active.value)?.id ?: 0L

    /** Starts a shell and makes it the active tab. Null when the PTY failed. */
    fun open(cols: Int, rows: Int, shell: String, home: String): TerminalTab? {
        val id = runCatching {
            NativeTerminal.nativeStart(cols, rows, shell, home)
        }.getOrDefault(0L)
        if (id == 0L) return null
        val tab = TerminalTab(id)
        synchronized(lock) {
            val list = _tabs.value + tab
            _tabs.value = list
            _active.value = list.lastIndex
        }
        return tab
    }

    /** Removes [index] and releases its native session. Returns what is left. */
    fun close(index: Int): List<TerminalTab> {
        val tab = _tabs.value.getOrNull(index) ?: return _tabs.value
        runCatching { NativeTerminal.nativeStop(tab.id) }
        return synchronized(lock) {
            val list = _tabs.value.filterIndexed { i, _ -> i != index }
            _tabs.value = list
            _active.value = _active.value.coerceIn(0, (list.size - 1).coerceAtLeast(0))
            list
        }
    }

    /** Replaces the shell behind [index], keeping its position in the strip. */
    fun restart(index: Int, cols: Int, rows: Int, shell: String, home: String): TerminalTab? {
        val old = _tabs.value.getOrNull(index) ?: return null
        runCatching { NativeTerminal.nativeStop(old.id) }
        val id = runCatching {
            NativeTerminal.nativeStart(cols, rows, shell, home)
        }.getOrDefault(0L)
        if (id == 0L) {
            setExited(old.id, true)
            return null
        }
        val tab = TerminalTab(id)
        synchronized(lock) {
            _tabs.value = _tabs.value.mapIndexed { i, item -> if (i == index) tab else item }
            _active.value = index
        }
        return tab
    }

    fun setActive(index: Int) {
        if (index in _tabs.value.indices) _active.value = index
    }

    fun setTitle(id: Long, title: String) {
        synchronized(lock) {
            _tabs.value = _tabs.value.map { if (it.id == id) it.copy(title = title) else it }
        }
    }

    fun setExited(id: Long, exited: Boolean = true) {
        synchronized(lock) {
            _tabs.value = _tabs.value.map { if (it.id == id) it.copy(exited = exited) else it }
        }
    }

    /** Propagates a new grid size to every tab, visible or not. */
    fun resizeAll(cols: Int, rows: Int) {
        val ids = _tabs.value.map { it.id }
        ids.forEach { id -> runCatching { NativeTerminal.nativeResize(id, cols, rows) } }
    }

    fun stopAll() {
        val ids = synchronized(lock) {
            val ids = _tabs.value.map { it.id }
            _tabs.value = emptyList()
            _active.value = 0
            ids
        }
        ids.forEach { id -> runCatching { NativeTerminal.nativeStop(id) } }
    }
}
