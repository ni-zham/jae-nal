package com.stlyz.jaenal

/**
 * Immutable view of one screen update coming from the Rust core.
 *
 * Layout of [data]: 7 header ints then 4 ints per cell (codepoint, fg, bg, attr).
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

    private fun index(x: Int, y: Int): Int = (y * cols + x) * 4

    companion object {
        private const val HEADER = 7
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
                data = raw,
            )
        }
    }
}
