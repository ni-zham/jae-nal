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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pengaturan") },
        text = {
            Column {
                Text(
                    text = "Ukuran huruf: ${fontSp.roundToInt()} sp",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = fontSp,
                    onValueChange = onFontChange,
                    valueRange = Prefs.MIN_FONT_SP..Prefs.MAX_FONT_SP,
                    steps = 13,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Scrollback: $historySize baris",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = onClearHistory) {
                    Text("Bersihkan scrollback")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Tutup") }
        },
    )
}
