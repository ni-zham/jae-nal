package com.stlyz.jaenal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TerminalSelectionTest {

    @Test
    fun single_cell_selection_highlights_one_cell() {
        val selection = TerminalSelection.of(4, 2, 4, 2)
        assertEquals(4..4, selection.columnsFor(2, 10))
    }

    @Test
    fun clamps_to_visible_columns() {
        val selection = TerminalSelection(0, 0, 99, 0)
        assertEquals(0..4, selection.columnsFor(0, 5))
    }

    @Test
    fun row_outside_selection_is_null() {
        val selection = TerminalSelection(0, 1, 2, 1)
        assertNull(selection.columnsFor(0, 10))
        assertNull(selection.columnsFor(2, 10))
    }
}
