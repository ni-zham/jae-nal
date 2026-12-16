# jae-nal

Terminal emulator for Android: **Rust core** (PTY + VT screen model) and **Kotlin/Jetpack Compose** UI.

```
┌────────────────────────────── Android app process ──────────────────────────────┐
│                                                                                 │
│  Compose UI (Kotlin)                       jaenal-core (Rust, libjaenal_core.so) │
│  ┌────────────────────────┐   JNI        ┌─────────────────────────────────────┐  │
│  │ TerminalScreen (Canvas)│◄──snapshot───│ vt::Screen   grid, SGR, scrollback, │  │
│  │  drag = scrollback     │◄──poll───────│              alt screen, cursor, CSI │  │
│  │ TerminalKeyBar         │◄─scroll(dy)──│ session      registry, reader thread│  │
│  │ HiddenInput (IME)      │──write──────►│ pty          openpty + fork + exec  │  │
│  └────────────────────────┘              └──────────────────┬──────────────────┘  │
│                                                             │ master fd            │
└─────────────────────────────────────────────────────────────┼─────────────────────┘
                                                              ▼
                                                    /system/bin/sh (child)
```

The UI never parses escape sequences and never touches bytes from the shell: it asks the core
"did anything change?" and, if so, pulls a flat grid of cells. One `drawText` call per run of
identically styled cells keeps the renderer cheap at 60 Hz.

## Layout

| Path | What it is |
| --- | --- |
| `rust/src/vt.rs` | Screen model: cell grid, cursor, scroll region, scrollback ring buffer, alternate screen, UTF-8 decoding, SGR (basic + 256 + truecolor), CSI movement/erase/insert/delete |
| `rust/src/pty.rs` | `openpty` + `fork` + `execve`, window size (`TIOCSWINSZ`), hang-up on drop |
| `rust/src/session.rs` | Session registry, background reader thread feeding the screen model, dirty flag |
| `rust/src/jni_api.rs` | JNI exports mirroring `NativeTerminal.java` |
| `android/app/src/main/java/com/stlyz/jaenal/NativeTerminal.java` | `System.loadLibrary` + native declarations |
| `.../TerminalViewModel.kt` | Session lifetime, 16 ms poll loop, ordered PTY writes |
| `.../TerminalScreen.kt` | Canvas renderer, monospace cell metrics |
| `.../TerminalKeyBar.kt` | Esc / Tab / Ctrl / arrows / symbols the soft keyboard cannot send |
| `.../MainActivity.kt` | Wiring, hardware key handling, hidden IME field |

Snapshot format (`int[]`, 4 ints per cell after a 7 int header):

```
[cols, rows, cursorVisible, cursorX, cursorY, scrollOffset, historyLen,
 (codepoint, fg, bg, attr) * cols * rows]
```

The grid in a snapshot is already blended with scrollback, so the renderer never
knows whether you are looking at the live screen or 300 lines back.

## Build

Prerequisites: JDK 17+, Android SDK (compileSdk 37), Android NDK, Rust with the Android targets.

```bash
# 1. Rust targets (once)
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android

# 2. Cross-compile the core
export ANDROID_NDK_HOME=$HOME/Android/Sdk/ndk/27.0.12077973
cd rust && ./build-android.sh          # -> rust/target/jniLibs/<abi>/libjaenal_core.so

# 3. Build the app
cd ../android && ./gradlew :app:assembleDebug
```

`app/build.gradle.kts` also runs `rust/build-android.sh` from `preBuild`; it is non-fatal, so a
missing Rust toolchain only means you have to build the `.so` yourself before packaging.

```bash
# host-side screen model tests (no Android needed)
cd rust && cargo test
```

## What works today

- Interactive shell in a real PTY, streamed to a Compose canvas at 60 fps
- Colours: 16 ANSI, 256-colour and truecolor SGR, bold/dim/italic/underline/reverse
- Cursor movement, erase in line/display, insert/delete line/char, scroll region, autowrap
- Scrollback: 2000 lines, drag to scroll, tap the chip to jump back to the live screen,
  and typing snaps back automatically
- Alternate screen (`?47`, `?1047`, `?1049`) so `vim`, `less` and `htop` restore your
  shell history when they exit, without polluting scrollback
- UTF-8 input and output, window resize propagated as `SIGWINCH`
- Hardware keyboard (Enter, Backspace, Tab, arrows) and a Ctrl modifier for the soft keyboard

## Known gaps

- No mouse reporting, so `htop`/`mc` need keyboard navigation
- No text selection or copy/paste yet
- Emoji outside the BMP render as `?`
- The shell is `/system/bin/sh`, which is a minimal mksh. A full userland means shipping your
  own binaries and bootstrap, like Termux does; out of scope for now
- IME composing text is reset on every keystroke, so predictive input is basic
- `fork()` inside an app process is what every Android terminal does, but it is worth testing
  on low-memory devices

## Roadmap

1. Copy/paste with long-press selection over the cell grid
2. Mouse reporting (`?1000`/`?1006`) so `htop` and `mc` work with taps
3. Font size setting, fling scrolling, bell/haptic feedback
4. Optional: bundle a small userland so `ls`, `grep`, `git` exist

## License

MIT.
