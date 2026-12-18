package com.stlyz.jaenal

import android.graphics.Paint
import android.graphics.Typeface

/**
 * Font families the grid can use.
 *
 * A cell grid only works with a monospace face, so the list is filtered by
 * measuring: a family that is installed but proportional (or missing, in which
 * case `Typeface.create` silently returns the default) is dropped instead of
 * being offered and then rendering every row crooked.
 */
object TerminalFonts {

    const val DEFAULT = "monospace"

    /**
     * Families worth probing. The first is always present, the rest depend on
     * what the ROM ships: AOSP has `serif-monospace`, most vendors do not.
     */
    private val CANDIDATES = listOf(
        DEFAULT,
        "serif-monospace",
        "sans-serif-monospace",
        "monospace-medium",
        "cutive mono",
        "noto sans mono",
        "dejavu sans mono",
        "liberation mono",
        "roboto mono",
    )

    /** Every probe must advance the same width in a monospace face. */
    private const val PROBE = "MiW0."

    fun typeface(family: String): Typeface =
        runCatching { Typeface.create(family, Typeface.NORMAL) }.getOrDefault(Typeface.MONOSPACE)

    fun isMonospace(typeface: Typeface, textPx: Float): Boolean {
        if (textPx <= 0f) return false
        val paint = Paint().apply {
            this.typeface = typeface
            textSize = textPx
            isAntiAlias = true
        }
        val widths = PROBE.map { paint.measureText(it.toString()) }
        val min = widths.minOrNull() ?: 0f
        val max = widths.maxOrNull() ?: 0f
        return min > 0f && max - min <= 0.5f
    }

    /** Installed monospace families, default first, never empty. */
    fun available(textPx: Float): List<String> {
        val found = CANDIDATES.filter { isMonospace(typeface(it), textPx) }
        return if (found.contains(DEFAULT)) found else listOf(DEFAULT) + found
    }

    /** Falls back to the default family when the stored one no longer applies. */
    fun resolve(family: String, textPx: Float): Typeface {
        val face = typeface(family)
        return if (isMonospace(face, textPx)) face else Typeface.MONOSPACE
    }
}
