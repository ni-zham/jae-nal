package com.stlyz.jaenal

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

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
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val exited by vm.exited.collectAsStateWithLifecycle()
    var ctrl by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    fun emit(text: String) {
        if (text.isEmpty()) return
        if (ctrl && text.length == 1) {
            ctrl = false
            val control = ((text[0].uppercaseChar().code) and 0x1F).toChar()
            vm.send(control.toString())
        } else {
            vm.send(text.replace('\n', '\r'))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF101014))
            .windowInsetsPadding(WindowInsets.systemBars)
            .imePadding()
            .onPreviewKeyEvent { event -> handleHardwareKey(event) { emit(it) } },
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            TerminalScreen(
                snapshot = snapshot,
                modifier = Modifier.fillMaxSize(),
                onGridSize = vm::onGridSize,
                onScroll = vm::scroll,
            )
            ScrollBackChip(offset = snapshot?.scrollOffset ?: 0, onClick = vm::scrollToBottom)
            if (exited) {
                ExitedOverlay(onRestart = vm::restart)
            }
        }

        TerminalKeyBar(
            ctrlActive = ctrl,
            onKey = { key -> if (key.toggle) ctrl = !ctrl else emit(key.sequence) },
        )

        HiddenInput(
            focusRequester = focusRequester,
            onText = { emit(it) },
            onBackspace = { vm.send("\u007f") },
        )
    }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}

private fun handleHardwareKey(event: KeyEvent, emit: (String) -> Unit): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val sequence = when (event.key) {
        Key.Enter, Key.NumPadEnter -> "\r"
        Key.Backspace -> "\u007f"
        Key.Escape -> "\u001b"
        Key.Tab -> "\t"
        Key.DirectionUp -> "\u001b[A"
        Key.DirectionDown -> "\u001b[B"
        Key.DirectionLeft -> "\u001b[D"
        Key.DirectionRight -> "\u001b[C"
        else -> null
    } ?: return false
    emit(sequence)
    return true
}

@Composable
private fun ScrollBackChip(offset: Int, onClick: () -> Unit) {
    if (offset <= 0) return
    Box(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "\u2191 $offset baris \u00b7 kembali ke bawah",
            color = Color(0xFF101014),
            fontSize = 11.sp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF86E8DE))
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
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

/**
 * Off-screen text field used only to receive soft-keyboard input. The value is
 * always reset to empty so the IME stays in "typing" mode while every
 * character is forwarded straight to the PTY.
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
