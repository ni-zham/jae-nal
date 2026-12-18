package com.stlyz.jaenal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `OSC 8` targets arrive from the shell, so they arrive from whatever the user
 * ran. These tests pin the allowlist: a terminal opens web and mail links and
 * refuses everything else, including the schemes that would reach an app
 * component or the local filesystem.
 */
class TerminalLinksTest {

    @Test
    fun web_and_mail_links_are_openable() {
        assertEquals("https://example.com", TerminalLinks.sanitize("https://example.com"))
        assertEquals("http://example.com/a?b=c", TerminalLinks.sanitize("http://example.com/a?b=c"))
        assertEquals("mailto:a@example.com", TerminalLinks.sanitize("mailto:a@example.com"))
        // Surrounding whitespace is trimmed, upper case schemes are accepted.
        assertEquals("HTTPS://example.com", TerminalLinks.sanitize("  HTTPS://example.com  "))
    }

    @Test
    fun local_and_component_schemes_are_refused() {
        listOf(
            "javascript:alert(1)",
            "file:///data/data/com.stlyz.jaenal/files/x",
            "intent://scan/#Intent;scheme=zxing;end",
            "content://com.android.contacts/contacts/1",
            "data:text/html,<script>alert(1)</script>",
            "tel:+620000",
        ).forEach { assertNull(it, TerminalLinks.sanitize(it)) }
    }

    @Test
    fun relative_and_empty_targets_are_refused() {
        assertNull(TerminalLinks.sanitize(""))
        assertNull(TerminalLinks.sanitize("   "))
        assertNull(TerminalLinks.sanitize("example.com"))
        assertNull(TerminalLinks.sanitize("//example.com"))
        // A scheme with no body would open an empty tab.
        assertNull(TerminalLinks.sanitize("http:"))
        assertNull(TerminalLinks.sanitize("https://"))
    }

    @Test
    fun whitespace_and_control_characters_are_refused() {
        assertNull(TerminalLinks.sanitize("https://exa mple.com"))
        assertNull(TerminalLinks.sanitize("https://example.com/\u0000"))
        assertNull(TerminalLinks.sanitize("https://example.com/\n"))
    }

    @Test
    fun absurdly_long_targets_are_refused() {
        val long = "https://example.com/" + "a".repeat(2100)
        assertNull(TerminalLinks.sanitize(long))
        assertTrue(TerminalLinks.isOpenable("https://example.com/" + "a".repeat(100)))
        assertFalse(TerminalLinks.isOpenable("javascript:alert(1)"))
    }
}
