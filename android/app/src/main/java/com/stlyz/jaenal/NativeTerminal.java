package com.stlyz.jaenal;

/**
 * JNI bridge to the Rust core (crate `jaenal-core`, library `libjaenal_core.so`).
 *
 * Declared in Java rather than Kotlin so the native methods are guaranteed to
 * be static: the Rust side therefore receives (JNIEnv*, jclass, ...).
 */
public final class NativeTerminal {

    static {
        System.loadLibrary("jaenal_core");
    }

    private NativeTerminal() {
    }

    /** Starts a shell in a fresh PTY. Returns a session id, or 0 on failure. */
    public static native long nativeStart(int cols, int rows, String shell, String home);

    /** Hangs up the child process and frees the session. */
    public static native void nativeStop(long sessionId);

    /**
     * Writes bytes to the PTY. Every VT/ANSI sequence is produced by the
     * caller, so this is a raw byte pipe.
     */
    public static native int nativeWrite(long sessionId, byte[] data);

    /** Scrolls the viewport. Positive goes back in history, 0 jumps to live. */
    public static native void nativeScroll(long sessionId, int lines);

    /** Propagates a new grid size to the PTY (SIGWINCH). */
    public static native void nativeResize(long sessionId, int cols, int rows);

    /** 1 = screen changed, 0 = unchanged, -2 = unknown session. Clears the flag. */
    public static native int nativePoll(long sessionId);

    /** False once the child process is gone. */
    public static native boolean nativeIsAlive(long sessionId);

    /**
     * Grid snapshot:
     * [cols, rows, cursorVisible, cursorX, cursorY, (cp, fg, bg, attr) * cols * rows]
     * with 0xRRGGBB colours. Returns null for an unknown session.
     */
    public static native int[] nativeSnapshot(long sessionId);
}
