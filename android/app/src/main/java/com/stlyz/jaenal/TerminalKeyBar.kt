package com.stlyz.jaenal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val BAR_BG = Color(0xFF16161C)
private val KEY_BG = Color(0xFF23232B)
private val KEY_BG_ACTIVE = Color(0xFF86E8DE)
private val KEY_FG = Color(0xFFC8C8D0)
private val KEY_FG_ACTIVE = Color(0xFF101014)

private const val KEYS_PER_ROW = 6

data class KeySpec(
    val label: String,
    val sequence: String,
    val toggle: Boolean = false,
    /** Sequence used instead when the child enabled DECCKM (`?1h`). */
    val appCursorSequence: String? = null,
)

/** Keys a soft keyboard cannot send on its own. */
val DEFAULT_KEYS = listOf(
    KeySpec("ESC", "\u001b"),
    KeySpec("TAB", "\t"),
    KeySpec("CTRL", "", toggle = true),
    KeySpec("^C", "\u0003"),
    KeySpec("←", "\u001b[D", appCursorSequence = "\u001bOD"),
    KeySpec("→", "\u001b[C", appCursorSequence = "\u001bOC"),
    KeySpec("↑", "\u001b[A", appCursorSequence = "\u001bOA"),
    KeySpec("↓", "\u001b[B", appCursorSequence = "\u001bOB"),
    KeySpec("/", "/"),
    KeySpec("-", "-"),
    KeySpec("|", "|"),
    KeySpec("~", "~"),
)

@Composable
fun TerminalKeyBar(
    ctrlActive: Boolean,
    onKey: (KeySpec) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(BAR_BG)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        DEFAULT_KEYS.chunked(KEYS_PER_ROW).forEach { rowKeys ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                rowKeys.forEach { key ->
                    val active = key.toggle && ctrlActive
                    Text(
                        text = key.label,
                        color = if (active) KEY_FG_ACTIVE else KEY_FG,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (active) KEY_BG_ACTIVE else KEY_BG)
                            .clickable { onKey(key) }
                            .padding(vertical = 10.dp),
                    )
                }
            }
        }
    }
}
