package com.stlyz.jaenal

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.roundToInt

/** Window in which a second or third tap counts as a word or line selection. */
private const val MULTI_TAP_MS = 320L

class MainActivity : ComponentActivity() {

    // Requested once, on first launch: without it Android 13+ hides the
    // foreground service notification, and that notification is the way back to
    // a detached session.
    private val notifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        askForNotifications()
        setContent {
            JaenalTheme {
                TerminalRoute()
            }
        }
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) return
        runCatching { notifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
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
    val clipboard by vm.clipboard.collectAsStateWithLifecycle()
    val tabs by vm.tabs.collectAsStateWithLifecycle()
    val activeTab by vm.activeTab.collectAsStateWithLifecycle()

    var fontSp by remember { mutableFloatStateOf(prefs.fontSp) }
    var fontFamily by remember { mutableStateOf(prefs.fontFamily) }
    var bellSound by remember { mutableStateOf(prefs.bellSound) }
    // Rebuilt when the setting flips, because the tone generator is a native
    // handle that has to be released exactly once.
    val bellPlayer = remember(bellSound) { if (bellSound) BellSound() else null }
    DisposableEffect(bellPlayer) {
        onDispose { bellPlayer?.release() }
    }
    var ctrl by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var lastTapMs by remember { mutableLongStateOf(0L) }
    var lastTapCol by remember { mutableLongStateOf(-1L) }
    var lastTapRow by remember { mutableLongStateOf(-1L) }
    var tapCount by remember { mutableLongStateOf(0L) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(bell) {
        if (bell > 0) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            bellPlayer?.play()
        }
    }

    // A program that runs `printf '\033]52;c;...'` lands here: the native core
    // hands the decoded text over and we put it on the system clipboard.
    LaunchedEffect(clipboard) {
        if (clipboard.isNotEmpty()) copyText(context, clipboard)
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

    fun handleTap(col: Int, row: Int) {
        val now = System.currentTimeMillis()
        val sameCell = col == lastTapCol.toInt() && row == lastTapRow.toInt()
        if (now - lastTapMs <= MULTI_TAP_MS && sameCell) {
            tapCount += 1
        } else {
            tapCount = 1
        }
        lastTapMs = now
        lastTapCol = col.toLong()
        lastTapRow = row.toLong()

        when (tapCount) {
            2L -> {
                vm.selectWord(col, row)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            3L -> {
                vm.selectLine(row)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                tapCount = 0
            }
            else -> {
                // A single tap on a hyperlink opens it; otherwise the tap is a
                // click for whatever mouse tracking the child asked for. With
                // tracking on, the click wins so `vim` keeps working.
                val link = vm.linkAt(col, row)
                if (link != null && snapshot?.mouseReporting != true) {
                    openLink(context, link)
                } else {
                    vm.tap(col, row)
                }
            }
        }
        focusRequester.requestFocus()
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
            onFontStep = { delta -> zoom(delta.roundToInt()) },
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
                    focusRequester.requestFocus()
                }
            },
            onSettings = { showSettings = true },
        )

        TabStrip(
            tabs = tabs,
            activeIndex = activeTab,
            onSelect = { index ->
                vm.selectTab(index)
                focusRequester.requestFocus()
            },
            onClose = { index -> vm.closeTab(index) },
            onNew = {
                vm.newTab()
                focusRequester.requestFocus()
            },
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            TerminalScreen(
                snapshot = snapshot,
                fontSp = fontSp,
                fontFamily = fontFamily,
                selection = selection,
                modifier = Modifier.fillMaxSize(),
                contentDescription = stringResource(
                    R.string.a11y_terminal,
                    snapshot?.cols ?: 0,
                    snapshot?.rows ?: 0,
                ),
                forwardDrag = snapshot?.mouseReporting == true,
                onGridSize = vm::onGridSize,
                onScroll = vm::scroll,
                onTap = { col, row -> handleTap(col, row) },
                onLongPress = { col, row ->
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.beginSelection(col, row)
                },
                onSelectDrag = vm::extendSelection,
                onMouseDrag = vm::drag,
                onZoom = { delta -> zoom(delta) },
            )

            val scrolledBack = snapshot?.scrollOffset ?: 0
            if (scrolledBack > 0) {
                Text(
                    text = stringResource(R.string.scroll_back_chip, scrolledBack),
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
                    focusRequester.requestFocus()
                },
                onSelectAll = vm::selectAll,
                onCancel = {
                    vm.clearSelection()
                    focusRequester.requestFocus()
                },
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
            fontFamily = fontFamily,
            bellSound = bellSound,
            historySize = snapshot?.historySize ?: 0,
            onFontChange = {
                fontSp = it
                prefs.fontSp = it
            },
            onFontFamilyChange = { family ->
                fontFamily = family
                prefs.fontFamily = family
                focusRequester.requestFocus()
            },
            onBellChange = { on ->
                bellSound = on
                prefs.bellSound = on
            },
            onClearHistory = vm::clearHistory,
            onDismiss = { showSettings = false },
        )
    }

    // The notification exists for the time the app is away, not while the user
    // is typing, so it is started on ON_STOP and dropped on ON_START.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> SessionService.start(context)
                Lifecycle.Event.ON_START -> SessionService.hide(context)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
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
            text = title.ifEmpty { stringResource(R.string.app_name) },
            color = Color(0xFF86E8DE),
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 150.dp),
        )
        Spacer(Modifier.weight(1f))
        BarAction("\u2212", stringResource(R.string.action_font_smaller)) { onFontStep(-1f) }
        Text(
            text = fontSp.roundToInt().toString(),
            color = Color(0xFFC8C8D0),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
        BarAction("+", stringResource(R.string.action_font_larger)) { onFontStep(1f) }
        BarAction(stringResource(R.string.action_paste), null, onPaste)
        BarAction("\u2699", stringResource(R.string.action_settings), onSettings)
    }
}

@Composable
private fun BarAction(label: String, description: String?, onClick: () -> Unit) {
    // A description keeps the symbol-only buttons readable by TalkBack.
    val a11y =
        if (description.isNullOrEmpty()) {
            Modifier
        } else {
            Modifier.semantics { contentDescription = description }
        }
    Text(
        text = label,
        color = Color(0xFFC8C8D0),
        fontSize = 12.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .then(a11y)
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
        TextButton(onClick = onCopy) {
            Text(stringResource(R.string.action_copy), fontSize = 12.sp)
        }
        TextButton(onClick = onSelectAll) {
            Text(stringResource(R.string.action_select_all), fontSize = 12.sp)
        }
        TextButton(onClick = onCancel) {
            Text(stringResource(R.string.action_cancel), fontSize = 12.sp)
        }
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
            text = stringResource(R.string.shell_exited),
            color = Color(0xFFD4D4D4),
            style = MaterialTheme.typography.bodyLarge,
        )
        TextButton(onClick = onRestart) {
            Text(stringResource(R.string.action_restart))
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
            text = stringResource(R.string.native_missing_title),
            color = Color(0xFFFF6B6B),
            fontSize = 14.sp,
        )
        Text(
            text = stringResource(R.string.native_missing_body),
            color = Color(0xFFC8C8D0),
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/**
 * Hands a hyperlink to the system chooser. The URI has already been filtered by
 * [TerminalLinks], so `javascript:` and friends never get here.
 */
private fun openLink(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    runCatching { context.startActivity(intent) }
}

private fun copyText(context: Context, text: String) {
    if (text.isEmpty()) return
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText("jae-nal", text))
}

private fun pasteText(context: Context): String? {
    val manager =
        context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = manager.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    val item = clip.getItemAt(0) ?: return null
    return item.coerceToText(context)?.toString()?.takeIf { it.isNotEmpty() }
}

/**
 * Off-screen text field used only to receive soft-keyboard input. The value is
 * always reset to empty so the IME stays in typing mode while every character is
 * forwarded straight to the PTY. Autocorrect and suggestions are intentionally
 * left at the platform default: a terminal cannot rewrite what the user typed.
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
                updated.length < value.length ->
                    repeat(value.length - updated.length) { onBackspace() }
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
