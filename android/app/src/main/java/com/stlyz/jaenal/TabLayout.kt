package com.stlyz.jaenal

/**
 * Index arithmetic for the tab strip, kept out of the ViewModel so it can be
 * unit tested on the JVM without a device or a native library.
 */
internal object TabLayout {

    /**
     * Which tab is active after [closed] is removed, when [active] was the active
     * index before and [remaining] tabs survive the removal.
     *
     * Closing a tab before the active one shifts it down by one; closing one
     * after it changes nothing; closing the active tab hands over to the tab that
     * slid into its place, clamped to the new last index.
     */
    fun activeAfterClose(active: Int, closed: Int, remaining: Int): Int {
        if (remaining <= 0) return 0
        return when {
            closed < active -> active - 1
            closed > active -> active
            else -> active.coerceAtMost(remaining - 1)
        }
    }

    /** Short label for a tab: the OSC title, else `shell N`, capped for the strip. */
    fun label(title: String, fallback: String, maxChars: Int = 14): String {
        val text = title.ifEmpty { fallback }
        return if (text.length <= maxChars) text else text.take(maxChars)
    }
}
