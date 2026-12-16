package com.stlyz.jaenal;

/**
 * JNI bridge to the Rust core (crate `jaenal-core`, library `libjaenal_core.so`).
 *
 * Declared in Java rather than Kotlin so the native methods are guaranteed to be
 * static: the Rust side therefore receives (JNIEnv*, jclass, ...).
 *
 * The library load is guarded: a missing or ABI-mismatched .so turns into
 * {@link #AVAILABLE} == false instead of an ExceptionInInitializerError, and the
 * UI shows an explanation rather than crashing.
 */
public final class NativeTerminal {

    public static final boolean AVAILABLE;

    static {
        boolean loaded;
        try {
            System.loadLibrary("jaenal_core");
            loaded = true;
        } catch (Throwable error) {
            loaded = false;
        }
        AVAILABLE = loaded;
    }

    private NativeTerminal() {
    }

    /** Starts a shell in a fresh PTY. Returns a session id, or 0 on failure. */
    public static native long nativeStart(int cols, int rows, String shell, String home);

    /** Hangs up the child process and frees the session. */
    public static native void nativeStop(long sessionId);

    /**
     * Writes bytes to the PTY. Every VT/ANSI sequence is produced by the caller,
     * so this is a raw byte pipe.
     */
    public static native int nativeWrite(long sessionId, byte[] data);

    /** Scrolls the viewport. Positive goes back in history, 0 jumps to live. */
    public static native void nativeScroll(long sessionId, int lines);

    /** Drops the scrollback ring buffer. */
    public static native void nativeClearHistory(long sessionId);

    /**
     * Forwards a pointer event. kind: 0 press, 1 release, 2 wheel up, 3 wheel down.
     * Without mouse reporting enabled, wheel becomes an arrow key and clicks are dropped.
     */
    public static native void nativeMouse(long sessionId, int kind, int col, int row);

    /** Monotonic BEL counter, -1 for an unknown session. */
    public static native int nativeBellCount(long sessionId);

    /**
     * Window title set by the child through OSC 0 or OSC 2, or an empty string.
     * Only call this when the snapshot's title version changed.
     */
    public static native String nativeTitle(long sessionId);

    /**
     * Text the child copied with OSC 52, or an empty string. Only call this when
     * the snapshot's clipboard version changed.
     */
    public static native String nativeClipboard(long sessionId);

    /** Propagates a new grid size to the PTY (SIGWINCH). */
    public static native void nativeResize(long sessionId, int cols, int rows);

    /** 1 = screen changed, 0 = unchanged, -2 = unknown session. Clears the flag. */
    public static native int nativePoll(long sessionId);

    /** False once the child process is gone. */
    public static native boolean nativeIsAlive(long sessionId);

    /**
     * Grid snapshot:
     * [cols, rows, cursorVisible, cursorX, cursorY, scrollOffset, historyLen,
     *  (cp, fg, bg, attr) * cols * rows]
     * with 0xRRGGBB colours. Returns null for an unknown session.
     */
    public static native int[] nativeSnapshot(long sessionId);
}
