package com.stlyz.jaenal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for the snapshot decoder: the native grid is just an int
 * array, so the layout can be verified without a device or the .so file.
 */
class TerminalSnapshotTest {

    private val header = 12

    /** cols x rows grid where every cell is 'a' + row index, fg 0xFFFFFF, bg 0. */
    private fun grid(
        cols: Int,
        rows: Int,
        appCursor: Boolean = false,
        bracketedPaste: Boolean = false,
        titleVersion: Int = 0,
        mouseFlags: Int = 0,
        clipboardVersion: Int = 0,
        text: String? = null,
    ): IntArray {
        val data = IntArray(header + cols * rows * 4)
        data[0] = cols
        data[1] = rows
        data[2] = 1
        data[3] = 0
        data[4] = 0
        data[5] = 0
        data[6] = 0
        data[7] = if (appCursor) 1 else 0
        data[8] = if (bracketedPaste) 1 else 0
        data[9] = titleVersion
        data[10] = mouseFlags
        data[11] = clipboardVersion
        for (y in 0 until rows) {
            for (x in 0 until cols) {
                val i = header + (y * cols + x) * 4
                data[i] = if (text != null) ' ' else 'a'.code + y
                data[i + 1] = 0xFFFFFF
                data[i + 2] = 0x000000
                data[i + 3] = 0
            }
        }
        if (text != null) {
            // Row-major fill of the provided text, space padded.
            var n = 0
            for (ch in text) {
                if (n >= cols * rows) break
                data[header + n * 4] = ch.code
                n++
            }
        }
        return data
    }

    @Test
    fun parses_header() {
        val snap = TerminalSnapshot.parse(
            grid(
                4, 2,
                appCursor = true,
                bracketedPaste = true,
                titleVersion = 3,
                mouseFlags = TerminalSnapshot.MOUSE_ENABLED or TerminalSnapshot.MOUSE_DRAG,
                clipboardVersion = 7,
            ),
        )
        assertNotNull(snap)
        snap!!
        assertEquals(4, snap.cols)
        assertEquals(2, snap.rows)
        assertTrue(snap.cursorVisible)
        assertEquals(0, snap.scrollOffset)
        assertEquals(0, snap.historySize)
        assertTrue(snap.appCursor)
        assertTrue(snap.bracketedPaste)
        assertEquals(3, snap.titleVersion)
        assertEquals(7, snap.clipboardVersion)
        assertTrue(snap.mouseReporting)
        assertTrue(snap.mouseDrag)
    }

    @Test
    fun plain_mouse_reporting_is_not_a_drag() {
        val snap = TerminalSnapshot.parse(grid(2, 1, mouseFlags = TerminalSnapshot.MOUSE_ENABLED))!!
        assertTrue(snap.mouseReporting)
        assertFalse(snap.mouseDrag)
    }

    @Test
    fun wide_cells_do_not_break_text() {
        val data = grid(6, 1, text = "      ")
        data[header] = 0x4E2D
        // Cell 1 is the continuation half of the wide glyph.
        data[header + 3] = TerminalSnapshot.ATTR_WIDE_CONT
        data[header + 8] = 'a'.code
        data[header + 12] = 'b'.code
        val snap = TerminalSnapshot.parse(data)!!
        assertTrue(snap.isWideContinuation(1, 0))
        assertEquals("\u4E2Dab", snap.rowText(0))
        assertEquals("\u4E2Dab", snap.textIn(0, 0, 4, 0))
    }

    @Test
    fun astral_codepoints_survive_as_codepoints() {
        val data = grid(4, 1, text = "    ")
        data[header] = 0x1F600
        val snap = TerminalSnapshot.parse(data)!!
        assertEquals(0x1F600, snap.codePointAt(0, 0))
        assertEquals("\uD83D\uDE00", snap.rowText(0))
    }

    @Test
    fun word_range_covers_paths_and_identifiers() {
        val snap = TerminalSnapshot.parse(grid(20, 1, text = "ls /data/local/tmp"))!!
        assertEquals(3..16, snap.wordRangeAt(8, 0))
        assertEquals(0..1, snap.wordRangeAt(0, 0))
        // A space is its own single-cell selection.
        assertEquals(2..2, snap.wordRangeAt(2, 0))
    }

    @Test
    fun rejects_truncated_arrays() {
        assertNull(TerminalSnapshot.parse(IntArray(0)))
        assertNull(TerminalSnapshot.parse(IntArray(header - 1)))
        val short = grid(4, 2).copyOf(header + 4 * 2 * 4 - 1)
        assertNull(TerminalSnapshot.parse(short))
        val nullCols = grid(4, 2).also { it[0] = 0 }
        assertNull(TerminalSnapshot.parse(nullCols))
    }

    @Test
    fun reads_cells_by_grid_position() {
        val snap = TerminalSnapshot.parse(grid(3, 2))!!
        assertEquals('a'.code, snap.charAt(0, 0).code)
        assertEquals('b'.code, snap.charAt(2, 1).code)
        assertEquals(0xFFFFFFFF.toInt(), snap.fgAt(1, 1))
        assertEquals(0xFF000000.toInt(), snap.bgAt(1, 1))
        assertEquals(0, snap.attrAt(1, 1))
    }

    @Test
    fun text_in_trims_trailing_blanks() {
        val snap = TerminalSnapshot.parse(grid(5, 2, text = "hi   "))!!
        assertEquals("hi", snap.textIn(0, 0, 4, 0))
        assertEquals("", snap.textIn(3, 0, 4, 0))
        assertEquals("hi\n", snap.textIn(0, 0, 4, 1))
    }

    @Test
    fun selection_text_covers_both_rows() {
        val snap = TerminalSnapshot.parse(grid(5, 2, text = "abcdefghij"))!!
        val selection = TerminalSelection.of(2, 1, 1, 0)
        assertEquals("bcde\nfgh", snap.selectionText(selection))
    }

    @Test
    fun all_text_returns_whole_grid() {
        val snap = TerminalSnapshot.parse(grid(3, 2, text = "abcdef"))!!
        assertEquals("abc\ndef", snap.allText())
    }

    @Test
    fun selection_normalizes_in_both_directions() {
        val forward = TerminalSelection.of(1, 0, 3, 1)
        assertEquals(TerminalSelection(1, 0, 3, 1), forward)
        val backward = TerminalSelection.of(3, 1, 1, 0)
        assertEquals(forward, backward)
    }

    @Test
    fun columns_for_row() {
        val selection = TerminalSelection(2, 1, 3, 2)
        assertNull(selection.columnsFor(0, 10))
        assertEquals(2..9, selection.columnsFor(1, 10))
        assertEquals(0..3, selection.columnsFor(2, 10))
        assertNull(selection.columnsFor(3, 10))
        assertFalse(selection.columnsFor(1, 1) == 2..9)
    }
}
