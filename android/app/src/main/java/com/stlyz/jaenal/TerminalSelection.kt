package com.stlyz.jaenal

/** Inclusive cell range over the visible grid, normalized to top-left -> bottom-right. */
data class TerminalSelection(
    val startCol: Int,
    val startRow: Int,
    val endCol: Int,
    val endRow: Int,
) {

    /** Columns highlighted on [row], or null when the row is outside the selection. */
    fun columnsFor(row: Int, cols: Int): IntRange? {
        if (row < startRow || row > endRow) return null
        val from = if (row == startRow) startCol else 0
        val to = if (row == endRow) endCol else cols - 1
        val clampedFrom = from.coerceIn(0, (cols - 1).coerceAtLeast(0))
        val clampedTo = to.coerceIn(0, (cols - 1).coerceAtLeast(0))
        return if (clampedFrom > clampedTo) null else clampedFrom..clampedTo
    }

    companion object {
        fun of(anchorCol: Int, anchorRow: Int, cursorCol: Int, cursorRow: Int): TerminalSelection {
            val anchorFirst =
                anchorRow < cursorRow || (anchorRow == cursorRow && anchorCol <= cursorCol)
            return if (anchorFirst) {
                TerminalSelection(anchorCol, anchorRow, cursorCol, cursorRow)
            } else {
                TerminalSelection(cursorCol, cursorRow, anchorCol, anchorRow)
            }
        }
    }
}
