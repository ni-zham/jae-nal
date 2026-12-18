package com.stlyz.jaenal

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

private val SURFACE = 0xFF101014.toInt()
private val DEFAULT_FG = 0xFFD4D4D4.toInt()
private val SELECTION = 0xFF2E7D74.toInt()
private val LINK_UNDERLINE = 0xFF86E8DE.toInt()

/** Smallest release velocity (px/ms) that still counts as a fling. */
private const val MIN_FLING = 0.15f
private const val FLING_DECAY = 0.92f
private const val FRAME_MS = 16f

/** One fling animation request; `stamp` makes repeated equal velocities distinct. */
private data class FlingRequest(val velocity: Float, val stamp: Long)

private fun pointerSpan(changes: List<PointerInputChange>): Float {
    if (changes.size < 2) return 0f
    return (changes[0].position - changes[1].position).getDistance()
}

/**
 * Draws the character grid with the platform text stack: one `drawText` call per
 * run of identically styled cells.
 *
 * Gestures are resolved by hand instead of stacking `detectTapGestures` and
 * `detectVerticalDragGestures`, so a long press can start a selection without
 * swallowing the drag that scrolls the scrollback, and a two-finger pinch can
 * resize the font.
 */
@Composable
fun TerminalScreen(
    snapshot: TerminalSnapshot?,
    fontSp: Float,
    selection: TerminalSelection?,
    fontFamily: String = TerminalFonts.DEFAULT,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    forwardDrag: Boolean = false,
    onGridSize: (cols: Int, rows: Int) -> Unit = { _, _ -> },
    onScroll: (Int) -> Unit = {},
    onTap: (col: Int, row: Int) -> Unit = { _, _ -> },
    onLongPress: (col: Int, row: Int) -> Unit = { _, _ -> },
    onSelectDrag: (col: Int, row: Int) -> Unit = { _, _ -> },
    onMouseDrag: (col: Int, row: Int) -> Unit = { _, _ -> },
    onZoom: (Int) -> Unit = {},
) {
    val density = LocalDensity.current
    val textPx = with(density) { fontSp.sp.toPx() }

    val paint = remember {
        Paint().apply {
            typeface = Typeface.MONOSPACE
            isAntiAlias = true
        }
    }
    // The measured cell comes from the resolved face, so picking a family that
    // turned out to be proportional silently falls back instead of breaking the
    // grid (see TerminalFonts.resolve).
    val cellWidth = remember(textPx, fontFamily) {
        paint.typeface = TerminalFonts.resolve(fontFamily, textPx)
        paint.textSize = textPx
        paint.measureText("M")
    }
    val cellHeight = remember(textPx, fontFamily) {
        // Line height depends on the face as well, so the family is a key here
        // too; otherwise switching fonts keeps the old rows on screen.
        paint.typeface = TerminalFonts.resolve(fontFamily, textPx)
        paint.textSize = textPx
        val metrics = paint.fontMetrics
        (metrics.descent - metrics.ascent) * LINE_SPACING
    }

    var viewSize by remember { mutableStateOf(IntSize.Zero) }

    val cols = if (cellWidth > 0f) (viewSize.width / cellWidth).toInt() else 0
    val rows = if (cellHeight > 0f) (viewSize.height / cellHeight).toInt() else 0
    val selectionActive = selection != null

    LaunchedEffect(cols, rows) {
        if (cols > 0 && rows > 0) onGridSize(cols, rows)
    }

    var flingRequest by remember { mutableStateOf<FlingRequest?>(null) }

    LaunchedEffect(flingRequest) {
        val request = flingRequest ?: return@LaunchedEffect
        var velocity = request.velocity
        var carry = 0f
        while (abs(velocity) > MIN_FLING && cellHeight > 0f) {
            carry += velocity * FRAME_MS / cellHeight
            val lines = carry.toInt()
            if (lines != 0) {
                carry -= lines
                onScroll(lines)
            }
            velocity *= FLING_DECAY
            delay(FRAME_MS.toLong())
        }
        flingRequest = null
    }

    // Renamed so the semantics lambda cannot resolve the name back to itself.
    val a11yDescription = contentDescription
    val a11yModifier =
        if (a11yDescription.isNullOrEmpty()) {
            Modifier
        } else {
            Modifier.semantics { this.contentDescription = a11yDescription }
        }

    Canvas(
        modifier = modifier
            .background(Color(SURFACE))
            .clipToBounds()
            .then(a11yModifier)
            .onSizeChanged { viewSize = it }
            .pointerInput(cellWidth, cellHeight, selectionActive, forwardDrag, viewSize) {
                if (cellWidth <= 0f || cellHeight <= 0f) return@pointerInput
                val slop = viewConfiguration.touchSlop
                val longPressMs = viewConfiguration.longPressTimeoutMillis
                // Grid dimensions come from the live pointer scope so a rotation
                // or IME resize during a gesture cannot skew the mapping.
                val gridCols = (size.width / cellWidth).toInt().coerceAtLeast(1)
                val gridRows = (size.height / cellHeight).toInt().coerceAtLeast(1)

                fun cellAt(offset: Offset): Pair<Int, Int> {
                    val col = (offset.x / cellWidth).toInt().coerceIn(0, gridCols - 1)
                    val row = (offset.y / cellHeight).toInt().coerceIn(0, gridRows - 1)
                    return col to row
                }

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startCell = cellAt(down.position)
                    // 0 = undecided, 1 = scrolling, 2 = selecting, 3 = zoom,
                    // 4 = forwarding a mouse drag
                    var mode = 0
                    var scrollAccum = 0f
                    var lastCell = startCell
                    var lastY = down.position.y
                    var lastMs = down.uptimeMillis
                    var velocity = 0f
                    var lastSpan = 0f

                    while (true) {
                        val event = if (mode == 0) {
                            withTimeoutOrNull(longPressMs) { awaitPointerEvent() }
                        } else {
                            awaitPointerEvent()
                        }
                        if (event == null) {
                            // Held still past the long-press threshold.
                            mode = 2
                            onLongPress(startCell.first, startCell.second)
                            continue
                        }

                        // A second finger turns the gesture into a font zoom, so
                        // it never fights with scroll, drag or selection.
                        if (event.changes.size >= 2) {
                            val span = pointerSpan(event.changes)
                            if (mode != 3) {
                                mode = 3
                                lastSpan = span
                            } else if (lastSpan > 0f) {
                                val delta = span - lastSpan
                                if (abs(delta) > cellWidth * 3f) {
                                    onZoom(if (delta > 0f) 1 else -1)
                                    lastSpan = span
                                }
                            }
                            event.changes.forEach { it.consume() }
                            continue
                        }

                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (mode == 0) {
                                onTap(startCell.first, startCell.second)
                            } else if (mode == 1 && abs(velocity) > MIN_FLING) {
                                flingRequest = FlingRequest(velocity, change.uptimeMillis)
                            }
                            change.consume()
                            break
                        }

                        if (mode == 0) {
                            val moved = (change.position - down.position).getDistance()
                            if (moved > slop) {
                                mode = when {
                                    selectionActive -> 2
                                    forwardDrag -> 4
                                    else -> 1
                                }
                                if (mode == 2) {
                                    onLongPress(startCell.first, startCell.second)
                                    lastCell = startCell
                                }
                            }
                        }

                        when (mode) {
                            1 -> {
                                val dy = change.position.y - lastY
                                scrollAccum += dy
                                val lines = (scrollAccum / cellHeight).toInt()
                                if (lines != 0) {
                                    scrollAccum -= lines * cellHeight
                                    onScroll(lines)
                                }
                                val dt = (change.uptimeMillis - lastMs).coerceAtLeast(1L)
                                velocity = velocity * 0.6f + (dy / dt) * 0.4f
                            }
                            2 -> {
                                val cell = cellAt(change.position)
                                if (cell != lastCell) {
                                    lastCell = cell
                                    onSelectDrag(cell.first, cell.second)
                                }
                            }
                            4 -> {
                                val cell = cellAt(change.position)
                                if (cell != lastCell) {
                                    lastCell = cell
                                    onMouseDrag(cell.first, cell.second)
                                }
                            }
                        }

                        lastY = change.position.y
                        lastMs = change.uptimeMillis
                        change.consume()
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

        for (y in 0 until drawRows) {
            val highlight = selection?.columnsFor(y, drawCols)
            if (highlight != null) {
                drawRect(
                    color = Color(SELECTION),
                    topLeft = Offset(highlight.first * cw, y * ch),
                    size = Size((highlight.last - highlight.first + 1) * cw, ch),
                    alpha = 0.45f,
                )
            }

            var x = 0
            while (x < drawCols) {
                val rawAttr = snap.attrAt(x, y)
                if (rawAttr and TerminalSnapshot.ATTR_WIDE_CONT != 0) {
                    // Second half of a wide glyph: the glyph already covers it.
                    x++
                    continue
                }

                val fg = snap.fgAt(x, y)
                val bg = snap.bgAt(x, y)
                val linkId = snap.linkIdAt(x, y)
                val text = StringBuilder()
                text.appendCodePoint(snap.codePointAt(x, y))

                var end = x + 1
                while (end < drawCols) {
                    val rawNext = snap.attrAt(end, y)
                    if (rawNext and TerminalSnapshot.ATTR_WIDE_CONT != 0) {
                        end++
                        continue
                    }
                    if (rawNext != rawAttr || snap.fgAt(end, y) != fg || snap.bgAt(end, y) != bg) {
                        break
                    }
                    // A hyperlink is drawn per run, so the run has to end with it.
                    if (snap.linkIdAt(end, y) != linkId) break
                    text.appendCodePoint(snap.codePointAt(end, y))
                    end++
                }

                val reversed = rawAttr and TerminalSnapshot.ATTR_REVERSE != 0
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
                canvas.drawText(text, 0, text.length, x * cw, y * ch + baselineOffset, paint)

                if (linkId != 0) {
                    // Underline, not colour: the child already chose the colours
                    // and a hyperlink should not repaint them.
                    val lineY = y * ch + baselineOffset + 2f
                    drawLine(
                        color = Color(LINK_UNDERLINE),
                        start = Offset(x * cw, lineY),
                        end = Offset(end * cw, lineY),
                        strokeWidth = 1f,
                    )
                }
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
            val cursorText = StringBuilder().appendCodePoint(snap.codePointAt(cx, cy)).toString()
            paint.color = SURFACE
            canvas.drawText(cursorText, cx * cw, cy * ch + baselineOffset, paint)
        }

        // Two round handles make it obvious where the selection starts and ends.
        val sel = selection
        if (sel != null) {
            val radius = cw * 0.3f
            drawCircle(
                color = Color(SELECTION),
                radius = radius,
                center = Offset(sel.startCol * cw + cw / 2f, sel.startRow * ch + ch),
            )
            drawCircle(
                color = Color(SELECTION),
                radius = radius,
                center = Offset(sel.endCol * cw + cw / 2f, (sel.endRow + 1) * ch),
            )
        }
    }
}

private const val LINE_SPACING = 1.12f
