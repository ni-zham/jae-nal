# jae-nal

A terminal emulator for Android with a **Rust core** (PTY + VT screen model) and a
**Kotlin / Jetpack Compose** UI.

[![CI](https://github.com/ni-zham/jae-nal/actions/workflows/ci.yml/badge.svg)](https://github.com/ni-zham/jae-nal/actions/workflows/ci.yml)

```
┌─────────────────────────────── Android app process ───────────────────────────────┐
│                                                                                   │
│   Compose UI (Kotlin)                      jaenal-core (Rust, libjaenal_core.so)  │
│   ┌────────────────────────┐               ┌────────────────────────────────────┐ │
│   │ Canvas renderer        │  JNI          │ vt::Screen grid, SGR, wide, zero   │ │
│   │ drag = scrollback      │◄──snapshot─── │            scrollback, alt screen, │ │
│   │ long-press = select    │◄──poll─────── │            mouse modes, OSC 52,    │ │
│   │ pinch = font size      │──mouse──────► │            bell counter            │ │
│   │ TopBar / KeyBar        │◄─scroll(dy)── │ session    registry, reader thread │ │
│   │ HiddenInput (IME)      │──write──────► │ pty        openpty + fork + exec   │ │
│   └────────────────────────┘               └──────────────────┬─────────────────┘ │
│                                                               │ master fd         │
└───────────────────────────────────────────────────────────────┼───────────────────┘
                                                                ▼                    
                                                /system/bin/sh (child)               
```

The UI never parses escape sequences and never touches shell bytes: it asks the
core "did anything change?" and, if so, pulls a flat grid of cells. The renderer
draws one `drawText` per run of identically styled cells, which keeps it cheap at
60 Hz. Replies the child is waiting for (`CSI 6n`, mouse reports) go back through
the same core, on the reader thread that already owns the terminal state.

Deeper docs: [architecture](docs/ARCHITECTURE.md) and the
[supported protocol](docs/PROTOCOL.md).

## Layout

| Path | What it is |
| --- | --- |
| `rust/src/vt.rs` | Screen model: cell grid, cursor, scroll region, scrollback ring buffer, alternate screen, origin mode, mouse modes, bell counter, OSC title, OSC 52 clipboard, UTF-8 decoding, wide/zero-width cells, SGR (basic + 256 + truecolor), CSI movement/erase/insert/delete, DSR replies |
| `rust/src/pty.rs` | `openpty` + `fork` + `execve`, window size (`TIOCSWINSZ`), hang-up on drop |
| `rust/src/session.rs` | Session registry, background reader thread feeding the screen model, draining pending replies back to the PTY, dirty flag, ordered writes |
| `rust/src/jni_api.rs` | JNI exports mirroring `NativeTerminal.java` |
| `android/.../NativeTerminal.java` | `System.loadLibrary` (guarded) and the native declarations |
| `android/.../TerminalViewModel.kt` | Session lifetime, tab list, 16 ms poll loop for the visible session, ordered native calls, selection state, clipboard hand-off |
| `android/.../TabStrip.kt` | One chip per session: switch, close, new |
| `android/.../TabLayout.kt` | Pure tab index and label arithmetic, unit tested on the JVM |
| `android/.../TerminalScreen.kt` | Canvas renderer, monospace cell metrics, gesture arbitration (tap / scroll / select / pinch / mouse drag) |
| `android/.../TerminalSnapshot.kt` | Snapshot decoder, codepoint and attribute readers, text extraction |
| `android/.../TerminalSelection.kt` | Normalized cell range and per-row highlight math |
| `android/.../MainActivity.kt` | Top bar, settings wiring, clipboard, haptics, multi-tap, hardware keys |
| `android/.../TerminalKeyBar.kt` | Esc / Tab / Ctrl / arrows / symbols the soft keyboard cannot send |
| `android/.../Prefs.kt` | Font size persistence |

Snapshot format (`int[]`, 4 ints per cell after a 12 int header):

```
[cols, rows, cursorVisible, cursorX, cursorY, scrollOffset, historyLen,
 appCursor, bracketedPaste, titleVersion, mouseFlags, clipboardVersion,
 (codepoint, fg, bg, attr) * cols * rows]
```

Version counters (`titleVersion`, `clipboardVersion`) only change when the child
sets a new title or copies with `OSC 52`, so the UI pulls the string once per
event instead of every frame. The grid in a snapshot is already blended with
scrollback, so the renderer never knows whether you are looking at the live
screen or 300 lines back.

## Features

**Terminal**

- Interactive shell in a real PTY, streamed to a Compose canvas at 60 fps
- Colours: 16 ANSI, 256-colour and truecolor SGR, bold/dim/italic/underline/reverse
- Cursor movement, erase in line/display, insert/delete line/char, scroll region,
  autowrap, UTF-8 input and output
- Wide characters (CJK, most emoji) take two cells and never split at the right
  margin; zero-width marks are dropped instead of leaving stray cells; astral
  codepoints survive the JNI round trip as single codepoints
- Scrollback: 2000 lines, drag to scroll, fling inertia, tap the chip to jump
  back, typing snaps back automatically
- Alternate screen (`?47`, `?1047`, `?1049`), so `vim`, `less` and `htop` restore
  the shell without polluting scrollback
- Mouse reporting (`?1000`, `?1002`, `?1003`, `?1006`) including SGR and legacy
  encodings; taps click, drags become motion events for `?1002`/`?1003` apps
- Application cursor keys (`?1` / `DECCKM`), so arrows work inside `vim` and
  `less` instead of printing `[A`
- Bracketed paste (`?2004`): pasted text arrives as one block, unshell-like
  newlines stay literal
- Device status report: `CSI 5n` answered with `ESC[0n`, `CSI 6n` answered with
  the real cursor position, so editors and progress bars stop guessing
- Origin mode (`?6`): cursor addressing relative to the scroll region
- Window title from `OSC 0` / `OSC 2`, shown in the top bar
- `OSC 52` clipboard: a program can place text on the system clipboard; read
  requests are ignored on purpose
- Multiple sessions in a tab strip: each tab is its own PTY with its own
  scrollback, title and selection, and a hidden tab keeps running because the
  core keeps parsing whether or not the UI is looking
- `BEL` becomes a haptic tick

**Interaction**

| Gesture | Action |
| --- | --- |
| Tap | Focus the keyboard, and click for mouse-aware apps |
| Double tap | Select the word under the finger |
| Triple tap | Select the whole line |
| Long press | Start a selection; drag to extend |
| Drag | Scroll the scrollback, with fling inertia on release; forwards motion to `?1002`/`?1003` apps instead |
| Pinch | Change the font size, persisted like the top bar buttons |
| Top bar `Paste` | Send the clipboard to the shell |
| Selection bar `Copy` | Copy the selected cells |
| Top bar `−` / `+` | Change font size (8-22 sp, persisted) |
| Top bar `⚙` | Settings: font size, clear scrollback |
| Tab chip | Switch session, `×` closes it, `+` opens a new shell |

**Accessibility and language**

- The grid exposes a TalkBack description with the live column and row count
- The symbol-only bar buttons carry content descriptions
- Every user-facing string lives in `res/values/strings.xml`, with an Indonesian
  translation in `res/values-in/strings.xml`

**Engineering**

- 31 behavioural tests for the VT parser, runnable on the host (`cargo test`)
- 22 JVM unit tests for the snapshot decoder, text extraction, selection model
  and tab arithmetic, no device needed (`gradle :app:testDebugUnitTest`)
- Compose instrumentation tests for the tab strip, run on a device with
  `gradle :app:connectedDebugAndroidTest`
- CI: `cargo fmt --check`, `clippy -D warnings`, `cargo test`, unit tests,
  cross-compile, and a debug APK artifact
- Releases stamp `versionCode` from the commit count and `versionName` from the
  tag, so a Play upload never needs a manual bump
- Release builds run R8 with a keep rule for JNI entry points
- Guarded native load: a missing or ABI-mismatched `.so` shows an explanation
  instead of crashing
- No permissions requested at all (no `INTERNET`)

## Build

Prerequisites: JDK 17+, Android SDK (compileSdk 37), Android NDK, Rust with the
Android targets.

```bash
# 1. Rust targets (once)
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android

# 2. Cross-compile the core
export ANDROID_NDK_HOME=$HOME/Android/Sdk/ndk/27.0.12077973
cd rust && ./build-android.sh          # -> rust/target/jniLibs/<abi>/libjaenal_core.so

# 3. Build the app
cd ../android && gradle :app:assembleDebug
```

`app/build.gradle.kts` also runs `rust/build-android.sh` from `preBuild`; it is
non-fatal, so a missing Rust toolchain only means you have to build the `.so`
yourself before packaging.

Versions can be overridden from the command line, which is what the release
workflow does:

```bash
gradle :app:assembleRelease -PversionCode=57 -PversionName=0.3.0
```

> The Gradle wrapper JAR is not committed yet. Run `gradle wrapper --gradle-version 9.6.0`
> once in `android/` to get `./gradlew`; CI uses `gradle/actions/setup-gradle` instead.

```bash
# host-side screen model tests (no Android needed)
cd rust && cargo test
```

Or use the `Makefile` shortcuts: `make rust-test`, `make apk`, `make aab`.

### Release signing

Release builds are signed only when credentials are present, so a plain clone
still builds debug APKs with no secrets involved. Provide either
`android/keystore.properties` (copy `keystore.properties.example`) or these
environment variables:

| Variable | Meaning |
| --- | --- |
| `JAENAL_KEYSTORE` | absolute path to the `.jks` |
| `JAENAL_KEYSTORE_PASSWORD` | store password |
| `JAENAL_KEY_ALIAS` | key alias |
| `JAENAL_KEY_PASSWORD` | key password |

The `keystore.properties` file and every `*.jks` are git-ignored. Pushing a `v*`
tag runs `.github/workflows/release.yml`, which takes the keystore from the
`JAENAL_KEYSTORE_BASE64` secret (plus the three password/alias secrets), builds
`assembleRelease` and `bundleRelease`, and attaches both to the GitHub release.
Missing secrets degrade to an unsigned artifact instead of failing the run.

## Known gaps

- The shell is `/system/bin/sh`, a minimal mksh. A full userland means shipping
  your own binaries and bootstrap, like Termux does
- Only the visible tab is polled, so a bell or title change in a background tab
  shows up when you switch to it, not the instant it happens
- Sessions do not survive the process: closing the app kills every shell, there
  is no detach and no split view
- IME composing text is reset on every keystroke, so predictive input is basic;
  autocorrect is deliberately left alone rather than silently rewriting input
- Selection stays inside the visible grid; scrolling with a selection active
  moves the highlight with the text instead of extending it into scrollback
- `OSC 8` hyperlinks are printed as plain text, not clickable
- No screenshot tests and no test for the gesture loop, so touch handling is
  still covered by the manual checklist in `CONTRIBUTING.md`

The full protocol matrix, including what is intentionally missing, lives in
[docs/PROTOCOL.md](docs/PROTOCOL.md).

## Roadmap

1. `OSC 8` hyperlinks and tap-to-open
2. Detach and restore sessions, so a tab survives leaving the app
3. Compose UI tests for gestures and the selection bar, plus screenshot tests
4. Font family picker, shipped `xterm-256color` terminfo, bell sound option
5. Optional: bundle a small userland so `ls`, `grep`, `git` exist

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Security notes are in [SECURITY.md](SECURITY.md),
release steps in [docs/RELEASING.md](docs/RELEASING.md), and the privacy policy in
[docs/PRIVACY.md](docs/PRIVACY.md).

## License

MIT, see [LICENSE](LICENSE).
