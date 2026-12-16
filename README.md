# jae-nal

A terminal emulator for Android with a **Rust core** (PTY + VT screen model) and a
**Kotlin / Jetpack Compose** UI.

[![CI](https://github.com/ni-zham/jae-nal/actions/workflows/ci.yml/badge.svg)](https://github.com/ni-zham/jae-nal/actions/workflows/ci.yml)

```
┌────────────────────────────── Android app process ──────────────────────────────┐
│                                                                                 │
│  Compose UI (Kotlin)                       jaenal-core (Rust, libjaenal_core.so) │
│  ┌────────────────────────┐   JNI        ┌─────────────────────────────────────┐  │
│  │ TerminalScreen (Canvas)│◄──snapshot───│ vt::Screen   grid, SGR, scrollback, │  │
│  │  drag = scrollback     │◄──poll───────│              alt screen, mouse, bell │  │
│  │  long-press = select   │──mouse──────────────────────────────────────────────│  │
│  │ TopBar / KeyBar        │◄─scroll(dy)──│ session      registry, reader thread│  │
│  │ HiddenInput (IME)      │──write──────►│ pty          openpty + fork + exec  │  │
│  └────────────────────────┘              └──────────────────┬──────────────────┘  │
│                                                             │ master fd            │
└─────────────────────────────────────────────────────────────┼─────────────────────┘
                                                              ▼
                                                    /system/bin/sh (child)
```

The UI never parses escape sequences and never touches shell bytes: it asks the
core "did anything change?" and, if so, pulls a flat grid of cells. The renderer
draws one `drawText` per run of identically styled cells, which keeps it cheap at
60 Hz.

Deeper docs: [architecture](docs/ARCHITECTURE.md) and the
[supported protocol](docs/PROTOCOL.md).

## Layout

| Path | What it is |
| --- | --- |
| `rust/src/vt.rs` | Screen model: cell grid, cursor, scroll region, scrollback ring buffer, alternate screen, mouse flags, bell counter, UTF-8 decoding, SGR (basic + 256 + truecolor), CSI movement/erase/insert/delete |
| `rust/src/pty.rs` | `openpty` + `fork` + `execve`, window size (`TIOCSWINSZ`), hang-up on drop |
| `rust/src/session.rs` | Session registry, background reader thread feeding the screen model, dirty flag, ordered writes |
| `rust/src/jni_api.rs` | JNI exports mirroring `NativeTerminal.java` |
| `android/.../NativeTerminal.java` | `System.loadLibrary` (guarded) and the native declarations |
| `android/.../TerminalViewModel.kt` | Session lifetime, 16 ms poll loop, ordered native calls, selection state |
| `android/.../TerminalScreen.kt` | Canvas renderer, monospace cell metrics, gesture arbitration (tap / scroll / select / pinch) |
| `android/.../TerminalSelection.kt` | Normalized cell range and per-row highlight math |
| `android/.../MainActivity.kt` | Top bar, settings wiring, clipboard, haptics, hardware keys |
| `android/.../TerminalKeyBar.kt` | Esc / Tab / Ctrl / arrows / symbols the soft keyboard cannot send |
| `android/.../Prefs.kt` | Font size persistence |

Snapshot format (`int[]`, 4 ints per cell after a 10 int header):

```
[cols, rows, cursorVisible, cursorX, cursorY, scrollOffset, historyLen,
 appCursor, bracketedPaste, titleVersion,
 (codepoint, fg, bg, attr) * cols * rows]
```

The grid in a snapshot is already blended with scrollback, so the renderer never
knows whether you are looking at the live screen or 300 lines back.

## Features

**Terminal**

- Interactive shell in a real PTY, streamed to a Compose canvas at 60 fps
- Colours: 16 ANSI, 256-colour and truecolor SGR, bold/dim/italic/underline/reverse
- Cursor movement, erase in line/display, insert/delete line/char, scroll region,
  autowrap, UTF-8 input and output
- Scrollback: 2000 lines, drag to scroll, tap the chip to jump back, typing snaps
  back automatically
- Alternate screen (`?47`, `?1047`, `?1049`), so `vim`, `less` and `htop` restore
  the shell without polluting scrollback
- Mouse reporting (`?1000`, `?1002`, `?1003`, `?1006`) including SGR and legacy
  encodings; taps drive `htop`
- Application cursor keys (`?1` / `DECCKM`), so arrows work inside `vim` and
  `less` instead of printing `[A`
- Bracketed paste (`?2004`): pasted text arrives as one block, unshell-like
  newlines stay literal
- Window title from `OSC 0` / `OSC 2`, shown in the top bar
- `BEL` becomes a haptic tick

**Interaction**

| Gesture | Action |
| --- | --- |
| Tap | Focus the keyboard, and click for mouse-aware apps |
| Drag | Scroll the scrollback, with fling inertia on release |
| Long press | Start a selection; drag to extend |
| Pinch | Change the font size, persisted like the top bar buttons |
| Top bar `Paste` | Send the clipboard to the shell |
| Selection bar `Copy` | Copy the selected cells |
| Top bar `−` / `+` | Change font size (8-22 sp, persisted) |
| Top bar `⚙` | Settings: font size, clear scrollback |

**Engineering**

- 23 behavioural tests for the VT parser, runnable on the host (`cargo test`)
- JVM unit tests for the snapshot decoder and selection model, no device needed
  (`gradle :app:testDebugUnitTest`)
- CI: `cargo fmt --check`, `clippy -D warnings`, `cargo test`, unit tests,
  cross-compile, and a debug APK artifact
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

- Mouse *drag* reporting (`?1002` motion events) is not forwarded, only clicks
- `CSI 6n` (device status report) is not answered, so programs that query the
  cursor position fall back to guessing
- Copy is text-only: no HTML, no `OSC 52`, and selection is limited to the
  visible grid
- Emoji outside the BMP render as `?`, and wide CJK characters take one cell
- The shell is `/system/bin/sh`, a minimal mksh. A full userland means shipping
  your own binaries and bootstrap, like Termux does
- IME composing text is reset on every keystroke, so predictive input is basic
- The Compose gesture loop and the PTY have no automated tests, only the manual
  checklist in `CONTRIBUTING.md`

The full protocol matrix, including what is intentionally missing, lives in
[docs/PROTOCOL.md](docs/PROTOCOL.md).

## Roadmap

1. Answer `CSI 6n` and implement `?6` origin mode
2. Selection handles plus word/line selection on multi-tap
3. Forward mouse motion for `?1002`/`?1003`
4. Font family picker, terminfo for `xterm-256color`, bell sound option
5. Optional: bundle a small userland so `ls`, `grep`, `git` exist

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Security notes are in [SECURITY.md](SECURITY.md).

## License

MIT, see [LICENSE](LICENSE).
