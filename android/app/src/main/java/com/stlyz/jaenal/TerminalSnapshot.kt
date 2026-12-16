package com.stlyz.jaenal

/**
 * Immutable view of one screen update coming from the Rust core.
 *
 * Layout of [data]: 10 header ints then 4 ints per cell (codepoint, fg, bg, attr).
 * Cells already account for the scrollback offset, so the renderer just draws
 * whatever it is given.
 */
class TerminalSnapshot private constructor(
    val cols: Int,
    val rows: Int,
    val cursorVisible: Boolean,
    val cursorX: Int,
    val cursorY: Int,
    val scrollOffset: Int,
    val historySize: Int,
    val appCursor: Boolean,
    val bracketedPaste: Boolean,
    val titleVersion: Int,
    private val data: IntArray,
) {

    fun charAt(x: Int, y: Int): Char {
        val cp = data[HEADER + index(x, y)]
        // BMP only for now; astral codepoints would need a surrogate pair.
        return if (cp in 0..0xFFFF) cp.toChar() else '?'
    }

    fun fgAt(x: Int, y: Int): Int = data[HEADER + index(x, y) + 1] or OPAQUE

    fun bgAt(x: Int, y: Int): Int = data[HEADER + index(x, y) + 2] or OPAQUE

    fun attrAt(x: Int, y: Int): Int = data[HEADER + index(x, y) + 3]

    /** Text of the inclusive cell range, one string per row, trailing blanks trimmed. */
    fun textIn(startCol: Int, startRow: Int, endCol: Int, endRow: Int): String {
        val fromRow = startRow.coerceIn(0, rows - 1)
        val toRow = endRow.coerceIn(0, rows - 1)
        if (fromRow > toRow) return ""
        val out = StringBuilder()
        for (y in fromRow..toRow) {
            val from = if (y == fromRow) startCol.coerceIn(0, cols - 1) else 0
            val to = if (y == toRow) endCol.coerceIn(0, cols - 1) else cols - 1
            if (from > to) continue
            val line = StringBuilder()
            for (x in from..to) line.append(charAt(x, y))
            if (out.isNotEmpty()) out.append('\n')
            out.append(line.trimEnd())
        }
        return out.toString()
    }

    fun selectionText(selection: TerminalSelection): String =
        textIn(selection.startCol, selection.startRow, selection.endCol, selection.endRow)

    fun allText(): String = textIn(0, 0, cols - 1, rows - 1)

    private fun index(x: Int, y: Int): Int = (y * cols + x) * 4

    companion object {
        private const val HEADER = 10
        private val OPAQUE = 0xFF000000.toInt()

        const val ATTR_REVERSE = 16

        fun parse(raw: IntArray): TerminalSnapshot? {
            if (raw.size < HEADER) return null
            val cols = raw[0]
            val rows = raw[1]
            if (cols <= 0 || rows <= 0) return null
            if (raw.size < HEADER + cols * rows * 4) return null
            return TerminalSnapshot(
                cols = cols,
                rows = rows,
                cursorVisible = raw[2] != 0,
                cursorX = raw[3],
                cursorY = raw[4],
                scrollOffset = raw[5],
                historySize = raw[6],
                appCursor = raw[7] != 0,
                bracketedPaste = raw[8] != 0,
                titleVersion = raw[9],
                data = raw,
            )
        }
    }
}
