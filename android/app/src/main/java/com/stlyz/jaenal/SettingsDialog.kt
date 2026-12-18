package com.stlyz.jaenal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
fun SettingsDialog(
    fontSp: Float,
    fontFamily: String,
    bellSound: Boolean,
    historySize: Int,
    onFontChange: (Float) -> Unit,
    onFontFamilyChange: (String) -> Unit,
    onBellChange: (Boolean) -> Unit,
    onClearHistory: () -> Unit,
    onDismiss: () -> Unit,
) {
    val fontLabel = stringResource(R.string.settings_font, fontSp.roundToInt())
    val density = LocalDensity.current
    // Only families that actually measure as monospace are offered; the probe
    // runs at the current font size so a tiny face is not misjudged.
    val families = remember(fontSp) {
        TerminalFonts.available(with(density) { fontSp.sp.toPx() })
    }
    // A stored family can disappear after an update; show the one that is really
    // in use instead of a list with nothing ticked.
    val activeFamily = if (families.contains(fontFamily)) fontFamily else families.first()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_title)) },
        text = {
            Column {
                Text(
                    text = fontLabel,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = fontSp,
                    onValueChange = onFontChange,
                    valueRange = Prefs.MIN_FONT_SP..Prefs.MAX_FONT_SP,
                    steps = 13,
                    modifier = Modifier.semantics { contentDescription = fontLabel },
                )

                Text(
                    text = stringResource(R.string.settings_font_family),
                    style = MaterialTheme.typography.bodySmall,
                )
                families.forEach { family ->
                    val selected = family == activeFamily
                    Text(
                        text = (if (selected) "\u2713 " else "\u2003") + family,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .clickable { onFontFamilyChange(family) }
                            .padding(vertical = 4.dp),
                    )
                }

                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.settings_bell),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = bellSound, onCheckedChange = onBellChange)
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.settings_scrollback, historySize),
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = onClearHistory) {
                    Text(stringResource(R.string.settings_clear_scrollback))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}
