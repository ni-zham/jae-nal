package com.stlyz.jaenal

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.compose.ui.unit.dp

/**
 * Instrumented checks for the hand-written gesture loop in [TerminalScreen].
 *
 * The loop is the one part of the UI that cannot be unit tested: it needs real
 * pointer events and a real layout pass. These cases only assert that each
 * gesture lands in the right callback, which is what the manual checklist in
 * `CONTRIBUTING.md` used to be the only cover for.
 */
@RunWith(AndroidJUnit4::class)
class TerminalScreenGestureTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** Small dark grid, wide enough to survive any phone density. */
    private fun snapshot(cols: Int = 40, rows: Int = 24): TerminalSnapshot {
        val data = IntArray(TerminalSnapshot.HEADER + cols * rows * TerminalSnapshot.CELL)
        data[0] = cols
        data[1] = rows
        data[2] = 1
        data[12] = TerminalSnapshot.FORMAT_VERSION
        data[13] = 0
        for (i in 0 until cols * rows) {
            val base = TerminalSnapshot.HEADER + i * TerminalSnapshot.CELL
            data[base] = '.'.code
            data[base + 1] = 0xFFFFFF
            data[base + 2] = 0x000000
        }
        return requireNotNull(TerminalSnapshot.parse(data))
    }

    private fun setScreen(
        taps: MutableList<Pair<Int, Int>>,
        scrolls: MutableList<Int>,
        zooms: MutableList<Int>,
        longPresses: MutableList<Pair<Int, Int>>,
    ) {
        val snap = snapshot()
        composeRule.setContent {
            TerminalScreen(
                snapshot = snap,
                fontSp = 12f,
                selection = null,
                modifier = Modifier
                    .size(360.dp, 320.dp)
                    .testTag(TAG),
                onScroll = { scrolls.add(it) },
                onTap = { col, row -> taps.add(col to row) },
                onLongPress = { col, row -> longPresses.add(col to row) },
                onZoom = { zooms.add(it) },
            )
        }
    }

    @Test
    fun a_tap_reports_exactly_one_cell() {
        val taps = mutableListOf<Pair<Int, Int>>()
        setScreen(taps, mutableListOf(), mutableListOf(), mutableListOf())

        composeRule.onNodeWithTag(TAG).performTouchInput { click(center) }
        composeRule.waitForIdle()

        assertEquals(1, taps.size)
        val (col, row) = taps.single()
        assertTrue("col=$col", col in 0 until 40)
        assertTrue("row=$row", row in 0 until 24)
    }

    @Test
    fun a_vertical_drag_scrolls_the_scrollback() {
        val scrolls = mutableListOf<Int>()
        setScreen(mutableListOf(), scrolls, mutableListOf(), mutableListOf())

        composeRule.onNodeWithTag(TAG).performTouchInput {
            down(center)
            moveBy(Offset(0f, -40f))
            moveBy(Offset(0f, -80f))
            moveBy(Offset(0f, -120f))
            up()
        }
        composeRule.waitForIdle()

        // Dragging up moves forward in the buffer, which the shell sees as a
        // negative line count.
        assertTrue("scrolls=$scrolls", scrolls.isNotEmpty())
        assertTrue("scrolls=$scrolls", scrolls.sum() < 0)
    }

    @Test
    fun a_pinch_asks_for_a_font_step() {
        val zooms = mutableListOf<Int>()
        setScreen(mutableListOf(), mutableListOf(), zooms, mutableListOf())

        composeRule.onNodeWithTag(TAG).performTouchInput {
            down(0, Offset(centerX - 30f, centerY))
            down(1, Offset(centerX + 30f, centerY))
            moveTo(0, Offset(centerX - 150f, centerY))
            moveTo(1, Offset(centerX + 150f, centerY))
            up(0)
            up(1)
        }
        composeRule.waitForIdle()

        assertTrue("zooms=$zooms", zooms.isNotEmpty())
        // Fingers apart means a larger font.
        assertEquals(1, zooms.first())
    }

    @Test
    fun a_held_finger_starts_a_selection() {
        val longPresses = mutableListOf<Pair<Int, Int>>()
        setScreen(mutableListOf(), mutableListOf(), mutableListOf(), longPresses)

        composeRule.onNodeWithTag(TAG).performTouchInput { down(center) }
        // The long-press timer runs on real time (a `withTimeoutOrNull` inside
        // the gesture loop), not on the test's virtual frame clock, so the clock
        // has to actually pass. Keep this above the 500 ms platform timeout.
        Thread.sleep(LONG_PRESS_MS)
        composeRule.onNodeWithTag(TAG).performTouchInput { up() }
        composeRule.waitForIdle()

        assertTrue("longPresses=$longPresses", longPresses.isNotEmpty())
    }

    private companion object {
        const val TAG = "terminal"
        const val LONG_PRESS_MS = 900L
    }
}
