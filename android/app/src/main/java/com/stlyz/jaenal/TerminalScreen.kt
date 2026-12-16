package com.stlyz.jaenal

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp

private val SURFACE = 0xFF101014.toInt()
private val DEFAULT_FG = 0xFFD4D4D4.toInt()

/**
 * Draws the character grid with the platform text stack: one `drawText` call
 * per run of identically styled cells.
 */
@Composable
fun TerminalScreen(
    snapshot: TerminalSnapshot?,
    modifier: Modifier = Modifier,
    onGridSize: (cols: Int, rows: Int) -> Unit,
    onScroll: (Int) -> Unit = {},
) {
    val density = LocalDensity.current
    val textPx = with(density) { FONT_SIZE.sp.toPx() }

    val paint = remember {
        Paint().apply {
            typeface = Typeface.MONOSPACE
            isAntiAlias = true
            textSize = textPx
        }
    }
    val cellWidth = remember(textPx) {
        paint.textSize = textPx
        paint.measureText("M")
    }
    val cellHeight = remember(textPx) {
        paint.textSize = textPx
        val metrics = paint.fontMetrics
        (metrics.descent - metrics.ascent) * LINE_SPACING
    }

    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var dragAccumulator by remember { mutableFloatStateOf(0f) }

    val cols = if (cellWidth > 0f) (viewSize.width / cellWidth).toInt() else 0
    val rows = if (cellHeight > 0f) (viewSize.height / cellHeight).toInt() else 0

    LaunchedEffect(cols, rows) {
        if (cols > 0 && rows > 0) onGridSize(cols, rows)
    }

    Canvas(
        modifier = modifier
            .background(Color(SURFACE))
            .clipToBounds()
            .onSizeChanged { viewSize = it }
            .pointerInput(cellHeight) {
                if (cellHeight <= 0f) return@pointerInput
                detectVerticalDragGestures { _, dragAmount ->
                    dragAccumulator += dragAmount
                    val lines = (dragAccumulator / cellHeight).toInt()
                    if (lines != 0) {
                        dragAccumulator -= lines * cellHeight
                        onScroll(lines)
                    }
                }
            },
    ) {
        val snap = snapshot ?: return@Canvas
        val drawCols = minOf(cols, snap.cols)
        val drawRows = minOf(rows, snap.rows)
        if (drawCols <= 0 || drawRows <= 0) return@Canvas

        val cw = cellWidth
        val ch = cellHeight
        paint.textSize = textPx
        val baselineOffset = -paint.fontMetrics.ascent
        val canvas = drawContext.canvas.nativeCanvas

        val chars = CharArray(drawCols)
        for (y in 0 until drawRows) {
            for (x in 0 until drawCols) {
                chars[x] = snap.charAt(x, y)
            }
            var x = 0
            while (x < drawCols) {
                val fg = snap.fgAt(x, y)
                val bg = snap.bgAt(x, y)
                val attr = snap.attrAt(x, y)

                var end = x + 1
                while (end < drawCols) {
                    if (snap.fgAt(end, y) != fg ||
                        snap.bgAt(end, y) != bg ||
                        snap.attrAt(end, y) != attr
                    ) {
                        break
                    }
                    end++
                }

                val reversed = (attr and TerminalSnapshot.ATTR_REVERSE) != 0
                val bgColor = if (reversed) fg else bg
                val fgColor = if (reversed) bg else fg

                if (bgColor != SURFACE) {
                    drawRect(
                        color = Color(bgColor),
                        topLeft = Offset(x * cw, y * ch),
                        size = Size((end - x) * cw, ch),
                    )
                }

                paint.color = fgColor
                canvas.drawText(chars, x, end - x, x * cw, y * ch + baselineOffset, paint)
                x = end
            }
        }

        if (snap.cursorVisible) {
            val cx = snap.cursorX.coerceIn(0, drawCols - 1)
            val cy = snap.cursorY.coerceIn(0, drawRows - 1)
            drawRect(
                color = Color(DEFAULT_FG),
                topLeft = Offset(cx * cw, cy * ch),
                size = Size(cw, ch),
                alpha = 0.55f,
            )
            val cursorChar = charArrayOf(snap.charAt(cx, cy))
            paint.color = SURFACE
            canvas.drawText(cursorChar, 0, 1, cx * cw, cy * ch + baselineOffset, paint)
        }
    }
}

private const val FONT_SIZE = 13
private const val LINE_SPACING = 1.12f
