package com.stlyz.jaenal

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun SettingsDialog(
    fontSp: Float,
    historySize: Int,
    onFontChange: (Float) -> Unit,
    onClearHistory: () -> Unit,
    onDismiss: () -> Unit,
) {
    val fontLabel = stringResource(R.string.settings_font, fontSp.roundToInt())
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
