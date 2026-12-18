package com.stlyz.jaenal

import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Instrumented check for the tab strip: every session gets a chip, the fallback
 * label is used when the child never set a title, and the callbacks fire with
 * the index the strip was drawn with.
 *
 * Needs a device or emulator (`gradle :app:connectedDebugAndroidTest`), so it is
 * not part of the debug APK build.
 */
class TabStripTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun one_chip_per_session_and_clicks_are_reported() {
        var selected = -1
        var closed = -1
        var opened = 0
        composeRule.setContent {
            TabStrip(
                tabs = listOf(TerminalTab(1L), TerminalTab(2L, title = "vim")),
                activeIndex = 0,
                onSelect = { selected = it },
                onClose = { closed = it },
                onNew = { opened += 1 },
            )
        }

        // The first tab has no OSC title, so it shows the fallback label.
        composeRule.onNodeWithText("shell 1").assertExists()
        composeRule.onNodeWithText("vim").performClick()
        assertEquals(1, selected)

        composeRule.onNodeWithText("+").performClick()
        assertEquals(1, opened)

        composeRule.onAllNodesWithText("\u00d7")[1].performClick()
        assertEquals(1, closed)
    }

    @Test
    fun a_dead_session_is_marked_but_still_selectable() {
        var selected = -1
        composeRule.setContent {
            TabStrip(
                tabs = listOf(TerminalTab(1L, exited = true), TerminalTab(2L)),
                activeIndex = 1,
                onSelect = { selected = it },
                onClose = {},
                onNew = {},
            )
        }
        composeRule.onNodeWithText("shell 1 \u2717").performClick()
        assertEquals(0, selected)
    }
}
