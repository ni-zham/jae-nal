package com.stlyz.jaenal

/**
 * Immutable view of one screen update coming from the Rust core.
 *
 * Layout of [data]: 12 header ints then 4 ints per cell (codepoint, fg, bg,
 * attr). Cells already account for the scrollback offset, so the renderer just
 * draws whatever it is given. Codepoints are kept as ints, so characters
 * outside the BMP (emoji, rare CJK) render instead of turning into `?`.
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
    val mouseFlags: Int,
    val clipboardVersion: Int,
    private val data: IntArray,
) {

    /** The child asked for mouse reporting at all (`?1000`). */
    val mouseReporting: Boolean get() = mouseFlags and MOUSE_ENABLED != 0

    /** The child wants motion while a button is held (`?1002` / `?1003`). */
    val mouseDrag: Boolean get() = mouseFlags and (MOUSE_DRAG or MOUSE_MOVE) != 0

    fun codePointAt(x: Int, y: Int): Int {
        val cp = data[HEADER + index(x, y)]
        return if (cp < 0) 0 else cp
    }

    fun charAt(x: Int, y: Int): Char {
        val cp = codePointAt(x, y)
        // BMP only; callers that care about astral characters use codePointAt.
        return if (cp in 0..0xFFFF) cp.toChar() else '?'
    }

    fun fgAt(x: Int, y: Int): Int = data[HEADER + index(x, y) + 1] or OPAQUE

    fun bgAt(x: Int, y: Int): Int = data[HEADER + index(x, y) + 2] or OPAQUE

    fun attrAt(x: Int, y: Int): Int = data[HEADER + index(x, y) + 3]

    /** Second half of a double-width character: no glyph of its own. */
    fun isWideContinuation(x: Int, y: Int): Boolean = attrAt(x, y) and ATTR_WIDE_CONT != 0

    /** Text of one row, continuation cells skipped so wide characters stay tight. */
    fun rowText(y: Int): String {
        if (y !in 0 until rows) return ""
        val out = StringBuilder(cols)
        for (x in 0 until cols) {
            if (isWideContinuation(x, y)) continue
            out.appendCodePoint(codePointAt(x, y))
        }
        return out.toString().trimEnd()
    }

    /** Inclusive column range of the word under [x], or the single cell. */
    fun wordRangeAt(x: Int, y: Int): IntRange {
        if (cols <= 0) return 0..0
        val start = x.coerceIn(0, cols - 1)
        if (!isWordCode(codePointAt(start, y))) return start..start
        var left = start
        while (left > 0 && isWordCode(codePointAt(left - 1, y))) left--
        var right = start
        while (right + 1 < cols && isWordCode(codePointAt(right + 1, y))) right++
        return left..right
    }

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
            for (x in from..to) {
                if (isWideContinuation(x, y)) continue
                line.appendCodePoint(codePointAt(x, y))
            }
            if (out.isNotEmpty()) out.append('\n')
            out.append(line.trimEnd())
        }
        return out.toString()
    }

    fun selectionText(selection: TerminalSelection): String =
        textIn(selection.startCol, selection.startRow, selection.endCol, selection.endRow)

    fun allText(): String = textIn(0, 0, cols - 1, rows - 1)

    private fun index(x: Int, y: Int): Int = (y * cols + x) * 4

    private fun isWordCode(cp: Int): Boolean {
        if (cp in 'a'.code..'z'.code) return true
        if (cp in 'A'.code..'Z'.code) return true
        if (cp in '0'.code..'9'.code) return true
        return cp == '_'.code || cp == '/'.code || cp == '.'.code ||
            cp == '-'.code || cp == '~'.code || cp == ':'.code
    }

    companion object {
        private const val HEADER = 12
        private val OPAQUE = 0xFF000000.toInt()

        const val ATTR_REVERSE = 16
        const val ATTR_WIDE_CONT = 32

        const val MOUSE_ENABLED = 1
        const val MOUSE_SGR = 2
        const val MOUSE_DRAG = 4
        const val MOUSE_MOVE = 8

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
                mouseFlags = raw[10],
                clipboardVersion = raw[11],
                data = raw,
            )
        }
    }
}
