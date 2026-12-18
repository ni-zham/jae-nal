package com.stlyz.jaenal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val STRIP_BG = Color(0xFF0D0D11)
private val TAB_IDLE = Color(0xFF15151B)
private val TAB_ACTIVE = Color(0xFF1D2A28)
private val TAB_TEXT = Color(0xFFC8C8D0)
private val TAB_TEXT_ACTIVE = Color(0xFF86E8DE)
private val TAB_DEAD = Color(0xFF7A5A5A)

/**
 * One chip per PTY session. The strip scrolls horizontally because a phone in
 * portrait has room for three chips at most, and the active tab is highlighted
 * with the same teal the rest of the UI uses.
 */
@Composable
fun TabStrip(
    tabs: List<TerminalTab>,
    activeIndex: Int,
    onSelect: (Int) -> Unit,
    onClose: (Int) -> Unit,
    onNew: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tabs.isEmpty()) return
    val stripLabel = stringResource(R.string.a11y_tabs)
    // Hoisted: `semantics {}` is not a composable scope, so resource lookups
    // have to happen before it.
    val newTabLabel = stringResource(R.string.tab_new)
    Row(
        modifier = modifier
            .background(STRIP_BG)
            .horizontalScroll(rememberScrollState())
            .semantics { contentDescription = stripLabel }
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, tab ->
            val active = index == activeIndex
            val fallback = stringResource(R.string.tab_default, index + 1)
            val label = TabLayout.label(tab.title, fallback)
            val closeLabel = stringResource(R.string.tab_close, index + 1)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                    .background(if (active) TAB_ACTIVE else TAB_IDLE)
                    .clickable { onSelect(index) }
                    .padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (tab.exited) "$label \u2717" else label,
                    color = when {
                        tab.exited -> TAB_DEAD
                        active -> TAB_TEXT_ACTIVE
                        else -> TAB_TEXT
                    },
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 120.dp),
                )
                if (tabs.size > 1) {
                    Text(
                        text = "\u00d7",
                        color = TAB_TEXT,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { onClose(index) }
                            .semantics { contentDescription = closeLabel }
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
        }
        Text(
            text = "+",
            color = TAB_TEXT_ACTIVE,
            fontSize = 14.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable(onClick = onNew)
                .semantics { contentDescription = newTabLabel }
                .padding(horizontal = 10.dp, vertical = 2.dp),
        )
    }
}
