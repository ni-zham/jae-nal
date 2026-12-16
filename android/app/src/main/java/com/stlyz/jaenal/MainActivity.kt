package com.stlyz.jaenal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            JaenalTheme {
                TerminalRoute()
            }
        }
    }
}

@Composable
private fun TerminalRoute(vm: TerminalViewModel = viewModel()) {
    if (!vm.nativeAvailable) {
        NativeUnavailableScreen()
        return
    }

    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val prefs = remember { Prefs(context) }

    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val exited by vm.exited.collectAsStateWithLifecycle()
    val selection by vm.selection.collectAsStateWithLifecycle()
    val bell by vm.bell.collectAsStateWithLifecycle()
    val title by vm.title.collectAsStateWithLifecycle()

    var fontSp by remember { mutableFloatStateOf(prefs.fontSp) }
    var ctrl by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(bell) {
        if (bell > 0) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    val appCursor = snapshot?.appCursor == true
    val bracketedPaste = snapshot?.bracketedPaste == true

    fun sendRaw(text: String) {
        if (text.isNotEmpty()) vm.send(text)
    }

    fun emit(text: String) {
        if (text.isEmpty()) return
        if (ctrl && text.length == 1) {
            ctrl = false
            val control = ((text[0].uppercaseChar().code) and 0x1F).toChar()
            sendRaw(control.toString())
        } else {
            sendRaw(text.replace('\n', '\r'))
        }
    }

    fun zoom(delta: Int) {
        val next = (fontSp + delta).coerceIn(Prefs.MIN_FONT_SP, Prefs.MAX_FONT_SP)
        if (next == fontSp) return
        fontSp = next
        prefs.fontSp = next
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF101014))
            .windowInsetsPadding(WindowInsets.systemBars)
            .imePadding()
            .onPreviewKeyEvent { event -> handleHardwareKey(event, appCursor) { emit(it) } },
    ) {
        TopBar(
            title = title,
            fontSp = fontSp,
            onFontStep = { delta ->
                val next = (fontSp + delta).coerceIn(Prefs.MIN_FONT_SP, Prefs.MAX_FONT_SP)
                fontSp = next
                prefs.fontSp = next
            },
            onPaste = {
                val text = pasteText(context)
                if (!text.isNullOrEmpty()) {
                    // Bracketed paste keeps newlines literal and stops the shell
                    // from seeing the pasted text as typed input.
                    if (bracketedPaste) {
                        sendRaw("\u001b[200~" + text + "\u001b[201~")
                    } else {
                        emit(text)
                    }
                }
            },
            onSettings = { showSettings = true },
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            TerminalScreen(
                snapshot = snapshot,
                fontSp = fontSp,
                selection = selection,
                modifier = Modifier.fillMaxSize(),
                onGridSize = vm::onGridSize,
                onScroll = vm::scroll,
                onTap = { col, row ->
                    vm.tap(col, row)
                    focusRequester.requestFocus()
                },
                onLongPress = { col, row ->
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.beginSelection(col, row)
                },
                onSelectDrag = vm::extendSelection,
                onZoom = { delta -> zoom(delta) },
            )

            val scrolledBack = snapshot?.scrollOffset ?: 0
            if (scrolledBack > 0) {
                Text(
                    text = "\u2191 $scrolledBack baris \u00b7 kembali ke bawah",
                    color = Color(0xFF101014),
                    fontSize = 11.sp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF86E8DE))
                        .clickable(onClick = vm::scrollToBottom)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            if (exited) {
                ExitedOverlay(onRestart = vm::restart)
            }
        }

        if (selection != null) {
            SelectionBar(
                onCopy = {
                    copyText(context, vm.selectionText())
                    vm.clearSelection()
                },
                onSelectAll = vm::selectAll,
                onCancel = vm::clearSelection,
            )
        }

        TerminalKeyBar(
            ctrlActive = ctrl,
            onKey = { key ->
                when {
                    key.toggle -> ctrl = !ctrl
                    appCursor -> emit(key.appCursorSequence ?: key.sequence)
                    else -> emit(key.sequence)
                }
            },
        )

        HiddenInput(
            focusRequester = focusRequester,
            onText = { emit(it) },
            onBackspace = { vm.send("\u007f") },
        )
    }

    if (showSettings) {
        SettingsDialog(
            fontSp = fontSp,
            historySize = snapshot?.historySize ?: 0,
            onFontChange = {
                fontSp = it
                prefs.fontSp = it
            },
            onClearHistory = vm::clearHistory,
            onDismiss = { showSettings = false },
        )
    }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}

@Composable
private fun TopBar(
    title: String,
    fontSp: Float,
    onFontStep: (Float) -> Unit,
    onPaste: () -> Unit,
    onSettings: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF16161C))
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title.ifEmpty { "jae-nal" },
            color = Color(0xFF86E8DE),
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 150.dp),
        )
        Spacer(Modifier.weight(1f))
        BarAction("\u2212") { onFontStep(-1f) }
        Text(
            text = fontSp.roundToInt().toString(),
            color = Color(0xFFC8C8D0),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
        BarAction("+") { onFontStep(1f) }
        BarAction("Paste", onPaste)
        BarAction("\u2699", onSettings)
    }
}

@Composable
private fun BarAction(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        color = Color(0xFFC8C8D0),
        fontSize = 12.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

@Composable
private fun SelectionBar(onCopy: () -> Unit, onSelectAll: () -> Unit, onCancel: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF1D2A28))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onCopy) { Text("Copy", fontSize = 12.sp) }
        TextButton(onClick = onSelectAll) { Text("Semua", fontSize = 12.sp) }
        TextButton(onClick = onCancel) { Text("Batal", fontSize = 12.sp) }
    }
}

private fun handleHardwareKey(
    event: KeyEvent,
    appCursor: Boolean,
    emit: (String) -> Unit,
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val sequence = when (event.key) {
        Key.Enter, Key.NumPadEnter -> "\r"
        Key.Backspace -> "\u007f"
        Key.Escape -> "\u001b"
        Key.Tab -> "\t"
        Key.DirectionUp -> if (appCursor) "\u001bOA" else "\u001b[A"
        Key.DirectionDown -> if (appCursor) "\u001bOB" else "\u001b[B"
        Key.DirectionLeft -> if (appCursor) "\u001bOD" else "\u001b[D"
        Key.DirectionRight -> if (appCursor) "\u001bOC" else "\u001b[C"
        else -> null
    } ?: return false
    emit(sequence)
    return true
}

@Composable
private fun ExitedOverlay(onRestart: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xCC101014)),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "shell keluar",
            color = Color(0xFFD4D4D4),
            style = MaterialTheme.typography.bodyLarge,
        )
        TextButton(onClick = onRestart) {
            Text("Jalankan ulang")
        }
    }
}

@Composable
private fun NativeUnavailableScreen() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF101014))
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "libjaenal_core.so tidak bisa dimuat",
            color = Color(0xFFFF6B6B),
            fontSize = 14.sp,
        )
        Text(
            text = "Build ulang dengan `cd rust && ./build-android.sh`, lalu pastikan ABI " +
                "perangkat ada di rust/target/jniLibs (arm64-v8a untuk HP modern).",
            color = Color(0xFFC8C8D0),
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

private fun copyText(context: Context, text: String) {
    if (text.isEmpty()) return
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText("jae-nal", text))
}

private fun pasteText(context: Context): String? {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = manager.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    val item = clip.getItemAt(0) ?: return null
    return item.coerceToText(context)?.toString()?.takeIf { it.isNotEmpty() }
}

/**
 * Off-screen text field used only to receive soft-keyboard input. The value is
 * always reset to empty so the IME stays in typing mode while every character is
 * forwarded straight to the PTY.
 */
@Composable
private fun HiddenInput(
    focusRequester: FocusRequester,
    onText: (String) -> Unit,
    onBackspace: () -> Unit,
) {
    var value by remember { mutableStateOf("") }

    BasicTextField(
        value = value,
        onValueChange = { updated ->
            when {
                updated.length > value.length -> onText(updated.substring(value.length))
                updated.length < value.length -> repeat(value.length - updated.length) { onBackspace() }
            }
            value = ""
        },
        modifier = Modifier
            .size(1.dp)
            .alpha(0f)
            .focusRequester(focusRequester),
        textStyle = TextStyle(color = Color.Transparent),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.None,
        ),
    )
}
