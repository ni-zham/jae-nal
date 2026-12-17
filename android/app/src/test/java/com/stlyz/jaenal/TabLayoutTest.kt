package com.stlyz.jaenal

import org.junit.Assert.assertEquals
import org.junit.Test

class TabLayoutTest {

    @Test
    fun closing_a_tab_before_the_active_one_shifts_it_down() {
        assertEquals(1, TabLayout.activeAfterClose(active = 2, closed = 0, remaining = 3))
    }

    @Test
    fun closing_a_tab_after_the_active_one_changes_nothing() {
        assertEquals(0, TabLayout.activeAfterClose(active = 0, closed = 2, remaining = 3))
    }

    @Test
    fun closing_the_active_tab_hands_over_to_the_next_one() {
        assertEquals(1, TabLayout.activeAfterClose(active = 1, closed = 1, remaining = 3))
    }

    @Test
    fun closing_the_last_tab_clamps_to_the_new_end() {
        assertEquals(2, TabLayout.activeAfterClose(active = 3, closed = 3, remaining = 3))
    }

    @Test
    fun closing_the_only_tab_returns_zero() {
        assertEquals(0, TabLayout.activeAfterClose(active = 0, closed = 0, remaining = 0))
    }

    @Test
    fun labels_prefer_the_title_and_fall_back_to_the_index() {
        assertEquals("vim", TabLayout.label("vim", "shell 1"))
        assertEquals("shell 2", TabLayout.label("", "shell 2"))
    }

    @Test
    fun labels_are_capped_for_the_strip() {
        assertEquals("0123456789abcd", TabLayout.label("0123456789abcdef", "shell 1"))
        assertEquals(
            "0123456789abcd",
            TabLayout.label("0123456789abcdef", "shell 1", maxChars = 14),
        )
    }
}
