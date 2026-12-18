package com.stlyz.jaenal

/**
 * Gatekeeper for `OSC 8` targets.
 *
 * The URI comes from whatever the shell printed, which means it comes from
 * whatever the user ran, a README they `cat`-ed, or a log line. The terminal is
 * a viewer here, not a browser: only the schemes a person would expect to tap
 * are allowed, so `javascript:`, `file:` and `intent:` never reach the system
 * chooser.
 *
 * Pure string logic on purpose, so it is unit tested on the JVM.
 */
object TerminalLinks {

    /** Schemes a terminal may hand to the system. */
    private val ALLOWED = setOf("http", "https", "mailto")

    /** Longer than any sane URL; also keeps the tap target cheap to store. */
    private const val MAX_LENGTH = 2048

    /** The URI when it is safe to open, null when it should stay plain text. */
    fun sanitize(raw: String): String? {
        val uri = raw.trim()
        if (uri.isEmpty() || uri.length > MAX_LENGTH) return null
        if (uri.any { it.isWhitespace() || it.isISOControl() }) return null
        // Surrounding whitespace is trimmed above; trailing/leading
        // control characters must still be refused before the trim hides them.
        if (raw.any { it.isISOControl() }) return null
        val scheme = uri.substringBefore(':', missingDelimiterValue = "").lowercase()
        if (scheme.isEmpty() || scheme !in ALLOWED) return null
        // "http:" alone has no host and would open an empty browser tab.
        if (uri.length <= scheme.length + 1) return null
        if (uri.contains("://") && uri.substringAfter("://").isEmpty()) return null
        return uri
    }

    fun isOpenable(raw: String): Boolean = sanitize(raw) != null
}
